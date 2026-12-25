package covers

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestMusicBrainzSearch(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !strings.Contains(r.URL.Query().Get("query"), `release:"Meteora"`) ||
			!strings.Contains(r.URL.Query().Get("query"), `artist:"Linkin Park"`) {
			t.Errorf("unexpected query: %s", r.URL.RawQuery)
		}
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"releases":[{"id":"release-id","title":"Meteora","artist-credit":[{"name":"Linkin Park"}]}]}`))
	}))
	defer server.Close()
	provider := NewMusicBrainz(server.Client(), "Musify-Test/1.0")
	provider.searchURL = server.URL
	provider.coverURL = server.URL + "/cover/"
	candidates, err := provider.Search(context.Background(), Query{Artist: "Linkin Park", Album: "Meteora", Title: "Numb"})
	if err != nil || len(candidates) != 1 {
		t.Fatalf("search: %+v, %v", candidates, err)
	}
	candidate := candidates[0]
	if candidate.ExternalID != "release-id" || candidate.URL != server.URL+"/cover/release-id/front" ||
		candidateScore(Query{Artist: "Linkin Park", Album: "Meteora", Title: "Numb"}, candidate) != 100 {
		t.Fatalf("unexpected candidate: %+v", candidate)
	}
}

func TestBraveSearch(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("X-Subscription-Token") != "secret" || !strings.Contains(r.URL.Query().Get("q"), "Meteora") {
			t.Errorf("unexpected request: %s", r.URL.RawQuery)
		}
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"results":[{"title":"Linkin Park Meteora album cover","page_url":"https://example.com/album","properties":{"url":"https://example.com/cover.jpg"}}]}`))
	}))
	defer server.Close()
	provider := NewBrave(server.Client(), server.URL, "secret")
	candidates, err := provider.Search(context.Background(), Query{Artist: "Linkin Park", Album: "Meteora"})
	if err != nil || len(candidates) != 1 || candidates[0].URL != "https://example.com/cover.jpg" {
		t.Fatalf("search: %+v, %v", candidates, err)
	}
}
