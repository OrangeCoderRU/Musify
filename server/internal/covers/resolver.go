package covers

import (
	"context"
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"errors"
	"fmt"
	"log"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"

	"musify/internal/model"
	"musify/internal/store"
)

type Config struct {
	Enabled        bool
	Fallback       bool
	MinScore       int
	RequestTimeout time.Duration
	RetryBase      time.Duration
}

type Resolver struct {
	database   *store.Store
	images     *ImageStore
	downloader *Downloader
	providers  *ProviderSet
	musicDir   string
	config     Config
	mu         sync.Mutex
	statusMu   sync.RWMutex
	current    string
}

func NewResolver(database *store.Store, images *ImageStore, downloader *Downloader, providers []Provider, musicDir string, config Config) *Resolver {
	if config.RequestTimeout == 0 {
		config.RequestTimeout = 10 * time.Second
	}
	if config.MinScore == 0 {
		config.MinScore = 80
	}
	if config.RetryBase == 0 {
		config.RetryBase = time.Minute
	}
	return &Resolver{database: database, images: images, downloader: downloader, providers: &ProviderSet{providers: providers}, musicDir: musicDir, config: config}
}

func (r *Resolver) Publish(ctx context.Context, tracks []model.Track, publish func(context.Context, []model.Track) (int, error)) (int, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if err := r.prepare(ctx, tracks); err != nil {
		return 0, err
	}
	return publish(ctx, tracks)
}

func (r *Resolver) prepare(ctx context.Context, tracks []model.Track) error {
	groups := make(map[string][]int)
	for index, track := range tracks {
		artist := effectiveArtist(track)
		key := store.AlbumID(artist, track.Album)
		groups[key] = append(groups[key], index)
	}
	keys := make([]string, 0, len(groups))
	for key := range groups {
		keys = append(keys, key)
	}
	sort.Strings(keys)
	for _, key := range keys {
		indices := groups[key]
		first := tracks[indices[0]]
		resolution := model.CoverResolution{
			AlbumKey: key, Artist: effectiveArtist(first), Album: first.Album, Title: first.Title,
			QueryHash: queryHash(first),
		}
		existing, err := r.database.CoverResolution(ctx, key)
		if err != nil && !errors.Is(err, sql.ErrNoRows) {
			return err
		}
		if err == nil && existing.Status == "manual" && r.coverExists(existing.CoverID) {
			assignCover(tracks, indices, existing.CoverID)
			continue
		}
		embedded := firstEmbedded(tracks, indices, r.coverExists)
		derived := err == nil && embedded != nil && existing.CoverID != nil && *embedded == *existing.CoverID &&
			existing.Provider != "embedded" && existing.Provider != "local" && existing.Status != "manual"
		if embedded != nil && !derived {
			if err == nil && existing.Status == "found" && existing.Provider == "embedded" &&
				existing.CoverID != nil && *existing.CoverID == *embedded {
				assignCover(tracks, indices, embedded)
				continue
			}
			if err := r.images.RecordExisting(ctx, *embedded, "embedded"); err != nil {
				return err
			}
			resolution.Status, resolution.CoverID, resolution.Provider = "found", embedded, "embedded"
			if err := r.database.SaveCoverResolution(ctx, resolution); err != nil {
				return err
			}
			assignCover(tracks, indices, embedded)
			continue
		}
		localID, err := r.localCover(ctx, first)
		if err != nil {
			return err
		}
		if localID != nil {
			resolution.Status, resolution.CoverID, resolution.Provider = "found", localID, "local"
			if err := r.database.SaveCoverResolution(ctx, resolution); err != nil {
				return err
			}
			assignCover(tracks, indices, localID)
			continue
		}
		if err == nil && existing.Status == "found" && r.coverExists(existing.CoverID) {
			assignCover(tracks, indices, existing.CoverID)
			continue
		}

		resolution.Status = "pending"
		if err == nil && existing.QueryHash == resolution.QueryHash {
			resolution.Status = existing.Status
			if resolution.Status == "found" || resolution.Status == "processing" {
				resolution.Status = "pending"
			}
			resolution.CoverID = existing.CoverID
			resolution.Provider = existing.Provider
			resolution.Attempts = existing.Attempts
			resolution.NextRetry = existing.NextRetry
			resolution.LastError = existing.LastError
		}
		if resolution.CoverID == nil && r.config.Fallback {
			id, generateErr := r.images.Generate(ctx, resolution.Artist, resolution.Album)
			if generateErr != nil {
				return generateErr
			}
			resolution.CoverID = &id
			resolution.Provider = "generated"
		}
		if resolution.Status == "" || resolution.Status == "found" {
			resolution.Status = "pending"
		}
		if err := r.database.SaveCoverResolution(ctx, resolution); err != nil {
			return err
		}
		assignCover(tracks, indices, resolution.CoverID)
	}
	validKeys := make(map[string]struct{}, len(groups))
	for key := range groups {
		validKeys[key] = struct{}{}
	}
	return r.database.PruneCoverResolutions(ctx, validKeys)
}

func (r *Resolver) localCover(ctx context.Context, track model.Track) (*string, error) {
	directory := filepath.Join(r.musicDir, filepath.FromSlash(path.Dir(track.Path)))
	for _, name := range []string{"cover.jpg", "cover.jpeg", "cover.png", "cover.webp", "folder.jpg", "front.jpg", "front.png"} {
		filePath := filepath.Join(directory, name)
		info, err := os.Stat(filePath)
		if err != nil || info.IsDir() || info.Size() > 10<<20 {
			continue
		}
		data, err := os.ReadFile(filePath)
		if err != nil {
			continue
		}
		id, err := r.images.Save(ctx, data, "local", "")
		if err != nil {
			log.Printf("invalid local cover %s: %v", filePath, err)
			continue
		}
		return &id, nil
	}
	return nil, nil
}

func (r *Resolver) Run(ctx context.Context) {
	if !r.config.Enabled {
		return
	}
	if err := r.database.ResetProcessingCovers(ctx); err != nil {
		log.Printf("reset cover queue: %v", err)
	}
	if err := r.database.RequeueEmptyCoverReviews(ctx); err != nil {
		log.Printf("requeue empty cover reviews: %v", err)
	}
	ticker := time.NewTicker(500 * time.Millisecond)
	defer ticker.Stop()
	for {
		r.processDue(ctx)
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
		}
	}
}

func (r *Resolver) processDue(ctx context.Context) {
	for ctx.Err() == nil {
		resolution, err := r.database.ClaimCoverResolution(ctx, time.Now().UTC())
		if errors.Is(err, sql.ErrNoRows) {
			return
		}
		if err != nil {
			log.Printf("claim cover task: %v", err)
			return
		}
		r.mu.Lock()
		r.setCurrent(resolution.Artist + " — " + resolution.Album)
		err = r.resolve(ctx, resolution)
		r.mu.Unlock()
		r.setCurrent("")
		if err != nil && ctx.Err() == nil {
			log.Printf("resolve cover for %s — %s: %v", resolution.Artist, resolution.Album, err)
		}
	}
}

func (r *Resolver) resolve(ctx context.Context, resolution model.CoverResolution) error {
	query := Query{Artist: resolution.Artist, Album: resolution.Album, Title: resolution.Title}
	candidates, searchErr := r.providers.Search(ctx, query)
	if searchErr != nil && len(candidates) == 0 {
		return r.scheduleRetry(ctx, resolution, searchErr)
	}
	candidates = sortCandidates(query, candidates)
	bestScore := 0
	if len(candidates) > 0 {
		bestScore = candidateScore(query, candidates[0])
	}
	var lastError error
	for _, candidate := range candidates {
		score := candidateScore(query, candidate)
		if score < r.config.MinScore {
			continue
		}
		requestCtx, cancel := context.WithTimeout(ctx, r.config.RequestTimeout)
		data, err := r.downloader.Download(requestCtx, candidate.URL)
		cancel()
		if err != nil {
			lastError = err
			continue
		}
		id, err := r.images.Save(ctx, data, candidate.Provider, candidate.SourceURL)
		if err != nil {
			lastError = err
			continue
		}
		resolution.Status = "found"
		resolution.CoverID = &id
		resolution.Provider = candidate.Provider
		resolution.ExternalID = candidate.ExternalID
		resolution.SourceURL = candidate.SourceURL
		resolution.Confidence = score
		resolution.NextRetry = nil
		resolution.LastError = ""
		return r.database.ApplyCoverResolution(ctx, resolution)
	}
	if lastError != nil {
		return r.scheduleRetry(ctx, resolution, lastError)
	}
	resolution.LastError = ""
	resolution.Confidence = bestScore
	resolution.Status = "not_found"
	if bestScore >= 60 {
		resolution.Status = "review"
		resolution.LastError = "candidate requires manual review"
	}
	next := time.Now().UTC().Add(30 * 24 * time.Hour)
	if resolution.Status == "not_found" {
		next = time.Now().UTC().Add(24 * time.Hour)
	}
	resolution.NextRetry = &next
	if resolution.Status == "review" {
		reviewCandidates := make([]model.CoverCandidate, 0, 5)
		seenURLs := make(map[string]struct{})
		for _, candidate := range candidates {
			score := candidateScore(query, candidate)
			if score < 60 {
				continue
			}
			if _, exists := seenURLs[candidate.URL]; exists {
				continue
			}
			seenURLs[candidate.URL] = struct{}{}
			reviewCandidates = append(reviewCandidates, model.CoverCandidate{
				Artist: candidate.Artist, Album: candidate.Album, Title: candidate.Title,
				ImageURL: candidate.URL, SourceURL: candidate.SourceURL, ExternalID: candidate.ExternalID,
				Provider: candidate.Provider, Confidence: score,
			})
			if len(reviewCandidates) == 5 {
				break
			}
		}
		if err := r.database.ReplaceCoverCandidates(ctx, resolution.AlbumKey, reviewCandidates); err != nil {
			return err
		}
	} else if err := r.database.ReplaceCoverCandidates(ctx, resolution.AlbumKey, nil); err != nil {
		return err
	}
	return r.database.ApplyCoverResolution(ctx, resolution)
}

func (r *Resolver) scheduleRetry(ctx context.Context, resolution model.CoverResolution, resolveErr error) error {
	resolution.Status = "retry"
	resolution.LastError = resolveErr.Error()
	delay := r.config.RetryBase
	for attempt := 1; attempt < resolution.Attempts && delay < 24*time.Hour; attempt++ {
		delay *= 2
	}
	if delay > 24*time.Hour {
		delay = 24 * time.Hour
	}
	next := time.Now().UTC().Add(delay)
	resolution.NextRetry = &next
	return r.database.ApplyCoverResolution(ctx, resolution)
}

func (r *Resolver) RetryFailed(ctx context.Context) error {
	return r.database.RetryFailedCovers(ctx)
}

func (r *Resolver) Reviews(ctx context.Context) ([]model.CoverReview, error) {
	return r.database.CoverReviews(ctx)
}

func (r *Resolver) PreviewCandidate(ctx context.Context, id int64) (string, error) {
	candidate, err := r.database.CoverCandidate(ctx, id)
	if err != nil {
		return "", err
	}
	requestCtx, cancel := context.WithTimeout(ctx, r.config.RequestTimeout)
	defer cancel()
	data, err := r.downloader.Download(requestCtx, candidate.ImageURL)
	if err != nil {
		return "", err
	}
	return r.images.Save(ctx, data, "candidate", candidate.SourceURL)
}

func (r *Resolver) SelectCandidate(ctx context.Context, id int64) (model.CoverResolution, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	candidate, err := r.database.CoverCandidate(ctx, id)
	if err != nil {
		return model.CoverResolution{}, err
	}
	resolution, err := r.database.CoverResolution(ctx, candidate.AlbumKey)
	if err != nil {
		return model.CoverResolution{}, err
	}
	if resolution.Status != "review" {
		return model.CoverResolution{}, fmt.Errorf("cover candidate is not awaiting review")
	}
	requestCtx, cancel := context.WithTimeout(ctx, r.config.RequestTimeout)
	data, err := r.downloader.Download(requestCtx, candidate.ImageURL)
	cancel()
	if err != nil {
		return model.CoverResolution{}, err
	}
	coverID, err := r.images.Save(ctx, data, candidate.Provider, candidate.SourceURL)
	if err != nil {
		return model.CoverResolution{}, err
	}
	resolution.Status = "manual"
	resolution.CoverID = &coverID
	resolution.Provider = candidate.Provider
	resolution.ExternalID = candidate.ExternalID
	resolution.SourceURL = candidate.SourceURL
	resolution.Confidence = 100
	resolution.NextRetry = nil
	resolution.LastError = ""
	return resolution, r.database.ApplyCoverResolution(ctx, resolution)
}

func (r *Resolver) Stats(ctx context.Context) (model.CoverStats, error) {
	stats, err := r.database.CoverStats(ctx)
	r.statusMu.RLock()
	stats.Current = r.current
	r.statusMu.RUnlock()
	return stats, err
}

func (r *Resolver) setCurrent(value string) {
	r.statusMu.Lock()
	r.current = value
	r.statusMu.Unlock()
}

func (r *Resolver) coverExists(id *string) bool {
	if id == nil {
		return false
	}
	info, err := os.Stat(filepath.Join(r.images.directory, *id))
	return err == nil && !info.IsDir()
}

func firstEmbedded(tracks []model.Track, indices []int, exists func(*string) bool) *string {
	for _, index := range indices {
		if exists(tracks[index].CoverID) {
			return tracks[index].CoverID
		}
	}
	return nil
}

func assignCover(tracks []model.Track, indices []int, id *string) {
	for _, index := range indices {
		tracks[index].CoverID = id
	}
}

func effectiveArtist(track model.Track) string {
	if track.AlbumArtist != nil && strings.TrimSpace(*track.AlbumArtist) != "" {
		return *track.AlbumArtist
	}
	return track.Artist
}

func queryHash(track model.Track) string {
	value := normalize(effectiveArtist(track)) + "\x00" + normalize(track.Album) + "\x00" + normalize(track.Title)
	hash := sha256.Sum256([]byte(value))
	return hex.EncodeToString(hash[:])
}

func sortCandidates(query Query, candidates []Candidate) []Candidate {
	sort.SliceStable(candidates, func(i, j int) bool {
		return candidateScore(query, candidates[i]) > candidateScore(query, candidates[j])
	})
	return candidates
}
