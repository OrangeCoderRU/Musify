package covers

import (
	"context"
	"crypto/tls"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"

	"golang.org/x/time/rate"
)

type Query struct {
	Artist string
	Album  string
	Title  string
}

type Candidate struct {
	Artist     string
	Album      string
	Title      string
	URL        string
	SourceURL  string
	ExternalID string
	Provider   string
}

type Provider interface {
	Search(ctx context.Context, query Query) ([]Candidate, error)
}

type Downloader struct {
	client   *http.Client
	maxBytes int64
}

func NewDownloader(timeout time.Duration, maxBytes int64, allowPrivate bool) *Downloader {
	dialer := &net.Dialer{Timeout: timeout, KeepAlive: 30 * time.Second}
	transport := &http.Transport{
		Proxy: http.ProxyFromEnvironment, ForceAttemptHTTP2: true,
		TLSClientConfig: &tls.Config{MinVersion: tls.VersionTLS12},
		DialContext: func(ctx context.Context, network, address string) (net.Conn, error) {
			host, port, err := net.SplitHostPort(address)
			if err != nil {
				return nil, err
			}
			addresses, err := remoteIPs(ctx, host, allowPrivate)
			if err != nil {
				return nil, err
			}
			var lastError error
			for _, ip := range addresses {
				connection, err := dialer.DialContext(ctx, network, net.JoinHostPort(ip.String(), port))
				if err == nil {
					return connection, nil
				}
				lastError = err
			}
			return nil, lastError
		},
	}
	client := &http.Client{
		Timeout:   timeout,
		Transport: transport,
		CheckRedirect: func(request *http.Request, via []*http.Request) error {
			if len(via) >= 5 {
				return fmt.Errorf("too many redirects")
			}
			return validateURL(request.URL, allowPrivate)
		},
	}
	return &Downloader{client: client, maxBytes: maxBytes}
}

func (d *Downloader) Client() *http.Client { return d.client }

func (d *Downloader) Download(ctx context.Context, address string) ([]byte, error) {
	request, err := http.NewRequestWithContext(ctx, http.MethodGet, address, nil)
	if err != nil {
		return nil, err
	}
	response, err := d.client.Do(request)
	if err != nil {
		return nil, err
	}
	defer response.Body.Close()
	if response.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("image returned HTTP %d", response.StatusCode)
	}
	if response.ContentLength > d.maxBytes {
		return nil, fmt.Errorf("image exceeds %d bytes", d.maxBytes)
	}
	data, err := io.ReadAll(io.LimitReader(response.Body, d.maxBytes+1))
	if err != nil {
		return nil, err
	}
	if int64(len(data)) > d.maxBytes {
		return nil, fmt.Errorf("image exceeds %d bytes", d.maxBytes)
	}
	return data, nil
}

func validateURL(value *url.URL, allowPrivate bool) error {
	if value.Scheme != "https" && value.Scheme != "http" {
		return fmt.Errorf("unsupported URL scheme")
	}
	if value.Hostname() == "" {
		return fmt.Errorf("missing URL host")
	}
	if allowPrivate {
		return nil
	}
	if ip := net.ParseIP(value.Hostname()); ip != nil {
		return validateIP(ip)
	}
	return nil
}

func remoteIPs(ctx context.Context, host string, allowPrivate bool) ([]net.IP, error) {
	if ip := net.ParseIP(host); ip != nil {
		if !allowPrivate {
			if err := validateIP(ip); err != nil {
				return nil, err
			}
		}
		return []net.IP{ip}, nil
	}
	addresses, err := net.DefaultResolver.LookupIPAddr(ctx, host)
	if err != nil {
		return nil, err
	}
	result := make([]net.IP, 0, len(addresses))
	for _, address := range addresses {
		if !allowPrivate {
			if err := validateIP(address.IP); err != nil {
				return nil, err
			}
		}
		result = append(result, address.IP)
	}
	if len(result) == 0 {
		return nil, fmt.Errorf("host has no IP addresses")
	}
	return result, nil
}

func validateIP(ip net.IP) error {
	if ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast() || ip.IsLinkLocalMulticast() ||
		ip.IsMulticast() || ip.IsUnspecified() {
		return fmt.Errorf("private or local image address is forbidden")
	}
	return nil
}

type MusicBrainzProvider struct {
	client    *http.Client
	userAgent string
	limiter   *rate.Limiter
	searchURL string
	coverURL  string
}

func NewMusicBrainz(client *http.Client, userAgent string) *MusicBrainzProvider {
	return &MusicBrainzProvider{
		client: client, userAgent: userAgent, limiter: rate.NewLimiter(rate.Every(time.Second), 1),
		searchURL: "https://musicbrainz.org/ws/2/release/", coverURL: "https://coverartarchive.org/release/",
	}
}

func (p *MusicBrainzProvider) Search(ctx context.Context, query Query) ([]Candidate, error) {
	if err := p.limiter.Wait(ctx); err != nil {
		return nil, err
	}
	expression := fmt.Sprintf(`release:"%s" AND artist:"%s"`, escapeLucene(query.Album), escapeLucene(query.Artist))
	if query.Album == "" {
		expression = fmt.Sprintf(`recording:"%s" AND artist:"%s"`, escapeLucene(query.Title), escapeLucene(query.Artist))
	}
	values := url.Values{"query": {expression}, "fmt": {"json"}, "limit": {"5"}}
	var response struct {
		Releases []struct {
			ID           string `json:"id"`
			Title        string `json:"title"`
			ArtistCredit []struct {
				Name string `json:"name"`
			} `json:"artist-credit"`
		} `json:"releases"`
	}
	if err := getJSON(ctx, p.client, p.searchURL+"?"+values.Encode(), p.userAgent, &response); err != nil {
		return nil, err
	}
	candidates := make([]Candidate, 0, len(response.Releases))
	for _, release := range response.Releases {
		artists := make([]string, 0, len(release.ArtistCredit))
		for _, credit := range release.ArtistCredit {
			artists = append(artists, credit.Name)
		}
		candidates = append(candidates, Candidate{
			Artist: strings.Join(artists, ", "), Album: release.Title, Title: query.Title,
			URL: p.coverURL + release.ID + "/front", SourceURL: "https://musicbrainz.org/release/" + release.ID,
			ExternalID: release.ID, Provider: "musicbrainz",
		})
	}
	return candidates, nil
}

type ITunesProvider struct {
	client    *http.Client
	limiter   *rate.Limiter
	searchURL string
}

func NewITunes(client *http.Client) *ITunesProvider {
	return &ITunesProvider{client: client, limiter: rate.NewLimiter(rate.Every(500*time.Millisecond), 1), searchURL: "https://itunes.apple.com/search"}
}

func (p *ITunesProvider) Search(ctx context.Context, query Query) ([]Candidate, error) {
	if err := p.limiter.Wait(ctx); err != nil {
		return nil, err
	}
	term := strings.TrimSpace(query.Artist + " " + firstNonEmpty(query.Album, query.Title))
	entity := "album"
	if query.Album == "" {
		entity = "song"
	}
	values := url.Values{"term": {term}, "entity": {entity}, "limit": {"5"}}
	var response struct {
		Results []struct {
			Artist   string `json:"artistName"`
			Album    string `json:"collectionName"`
			Title    string `json:"trackName"`
			Artwork  string `json:"artworkUrl100"`
			Source   string `json:"collectionViewUrl"`
			TrackURL string `json:"trackViewUrl"`
			ID       int64  `json:"collectionId"`
			TrackID  int64  `json:"trackId"`
		} `json:"results"`
	}
	if err := getJSON(ctx, p.client, p.searchURL+"?"+values.Encode(), "Musify/1.0", &response); err != nil {
		return nil, err
	}
	candidates := make([]Candidate, 0, len(response.Results))
	for _, result := range response.Results {
		if result.Artwork == "" {
			continue
		}
		artwork := strings.Replace(result.Artwork, "100x100", "1200x1200", 1)
		externalID := strconv.FormatInt(result.ID, 10)
		if entity == "song" {
			externalID = strconv.FormatInt(result.TrackID, 10)
		}
		candidates = append(candidates, Candidate{
			Artist: result.Artist, Album: result.Album, Title: result.Title, URL: artwork,
			SourceURL: firstNonEmpty(result.Source, result.TrackURL), ExternalID: externalID, Provider: "itunes",
		})
	}
	return candidates, nil
}

type BraveProvider struct {
	client   *http.Client
	apiKey   string
	endpoint string
	limiter  *rate.Limiter
}

func NewBrave(client *http.Client, endpoint, apiKey string) *BraveProvider {
	if endpoint == "" {
		endpoint = "https://api.search.brave.com/res/v1/images/search"
	}
	return &BraveProvider{client: client, endpoint: endpoint, apiKey: apiKey, limiter: rate.NewLimiter(rate.Every(time.Second), 1)}
}

func (p *BraveProvider) Search(ctx context.Context, query Query) ([]Candidate, error) {
	if p.apiKey == "" {
		return nil, nil
	}
	if err := p.limiter.Wait(ctx); err != nil {
		return nil, err
	}
	values := url.Values{"q": {strings.TrimSpace(query.Artist + " " + firstNonEmpty(query.Album, query.Title) + " album cover")}, "count": {"5"}}
	request, err := http.NewRequestWithContext(ctx, http.MethodGet, p.endpoint+"?"+values.Encode(), nil)
	if err != nil {
		return nil, err
	}
	request.Header.Set("X-Subscription-Token", p.apiKey)
	request.Header.Set("Accept", "application/json")
	response, err := p.client.Do(request)
	if err != nil {
		return nil, err
	}
	defer response.Body.Close()
	if response.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("web search returned HTTP %d", response.StatusCode)
	}
	var body struct {
		Results []struct {
			Title      string `json:"title"`
			PageURL    string `json:"page_url"`
			Properties struct {
				URL string `json:"url"`
			} `json:"properties"`
		} `json:"results"`
	}
	if err := json.NewDecoder(io.LimitReader(response.Body, 2<<20)).Decode(&body); err != nil {
		return nil, err
	}
	candidates := make([]Candidate, 0, len(body.Results))
	for _, result := range body.Results {
		if result.Properties.URL == "" {
			continue
		}
		candidates = append(candidates, Candidate{
			Title: result.Title, URL: result.Properties.URL, SourceURL: result.PageURL,
			Provider: "web", Artist: result.Title, Album: result.Title,
		})
	}
	return candidates, nil
}

func getJSON(ctx context.Context, client *http.Client, address, userAgent string, target any) error {
	request, err := http.NewRequestWithContext(ctx, http.MethodGet, address, nil)
	if err != nil {
		return err
	}
	request.Header.Set("Accept", "application/json")
	request.Header.Set("User-Agent", userAgent)
	response, err := client.Do(request)
	if err != nil {
		return err
	}
	defer response.Body.Close()
	if response.StatusCode != http.StatusOK {
		return nilOrHTTPError(response)
	}
	return json.NewDecoder(io.LimitReader(response.Body, 4<<20)).Decode(target)
}

func nilOrHTTPError(response *http.Response) error {
	return fmt.Errorf("metadata provider returned HTTP %d", response.StatusCode)
}

func escapeLucene(value string) string {
	value = strings.ReplaceAll(value, `\`, `\\`)
	return strings.ReplaceAll(value, `"`, `\"`)
}

func candidateScore(query Query, candidate Candidate) int {
	artistScore := similarity(query.Artist, candidate.Artist)
	albumValue, candidateAlbum := query.Album, candidate.Album
	if albumValue == "" {
		albumValue, candidateAlbum = query.Title, candidate.Title
	}
	score := int(artistScore*40 + similarity(albumValue, candidateAlbum)*55)
	if query.Album != "" && query.Title != "" && similarity(query.Title, candidate.Title) > 0.8 {
		score += 5
	}
	return score
}

func similarity(expected, actual string) float64 {
	expected, actual = normalize(expected), normalize(actual)
	if expected == "" || actual == "" {
		return 0
	}
	if expected == actual {
		return 1
	}
	if len(expected) >= 8 && len(actual) >= 8 && (strings.Contains(actual, expected) || strings.Contains(expected, actual)) {
		return 0.85
	}
	expectedTokens := strings.Fields(expected)
	actualSet := make(map[string]struct{})
	for _, token := range strings.Fields(actual) {
		actualSet[token] = struct{}{}
	}
	matches := 0
	for _, token := range expectedTokens {
		if _, exists := actualSet[token]; exists {
			matches++
		}
	}
	return float64(matches) / float64(max(len(expectedTokens), len(actualSet))) * 0.75
}

func normalize(value string) string {
	var builder strings.Builder
	separator := false
	for _, r := range strings.ToLower(strings.TrimSpace(value)) {
		switch {
		case r >= 'a' && r <= 'z' || r >= '0' && r <= '9' || r >= 'а' && r <= 'я' || r == 'ё':
			if separator && builder.Len() > 0 {
				builder.WriteByte(' ')
			}
			separator = false
			builder.WriteRune(r)
		default:
			separator = true
		}
	}
	return strings.TrimSpace(builder.String())
}

type ProviderSet struct {
	providers []Provider
	mu        sync.Mutex
}

func (p *ProviderSet) Search(ctx context.Context, query Query) ([]Candidate, error) {
	p.mu.Lock()
	defer p.mu.Unlock()
	var all []Candidate
	var lastError error
	for _, provider := range p.providers {
		candidates, err := provider.Search(ctx, query)
		if err != nil {
			lastError = err
			continue
		}
		all = append(all, candidates...)
	}
	if len(all) == 0 && lastError != nil {
		return nil, lastError
	}
	return all, nil
}
