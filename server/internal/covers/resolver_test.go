package covers

import (
	"bytes"
	"context"
	"image"
	"image/color"
	"image/png"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
	"time"

	"musify/internal/model"
	"musify/internal/store"
)

type fakeProvider struct {
	candidates []Candidate
	err        error
}

func (p fakeProvider) Search(context.Context, Query) ([]Candidate, error) {
	return p.candidates, p.err
}

func TestResolverPublishesFallbackAndReplacesIt(t *testing.T) {
	ctx := context.Background()
	root := t.TempDir()
	database, err := store.Open(ctx, filepath.Join(root, "data"))
	if err != nil {
		t.Fatal(err)
	}
	defer database.Close()
	imageServer := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Type", "image/png")
		_, _ = w.Write(testImage(t))
	}))
	defer imageServer.Close()
	provider := fakeProvider{candidates: []Candidate{{
		Artist: "Linkin Park", Album: "Meteora", Title: "Numb", URL: imageServer.URL,
		ExternalID: "release", Provider: "fake",
	}}}
	resolver := NewResolver(database, NewImageStore(filepath.Join(root, "data"), database),
		NewDownloader(2*time.Second, 2<<20, true), []Provider{provider}, filepath.Join(root, "music"),
		Config{Fallback: true, MinScore: 80, RequestTimeout: 2 * time.Second})
	tracks := []model.Track{
		{ID: "1", Path: "Linkin Park/Meteora/01.flac", Artist: "Linkin Park", Album: "Meteora", Title: "Numb"},
		{ID: "2", Path: "Linkin Park/Meteora/02.flac", Artist: "Linkin Park", Album: "Meteora", Title: "Faint"},
	}
	generation, err := resolver.Publish(ctx, tracks, database.PublishTracks)
	if err != nil || generation != 1 {
		t.Fatalf("publish: generation=%d err=%v", generation, err)
	}
	if tracks[0].CoverID == nil || tracks[1].CoverID == nil || *tracks[0].CoverID != *tracks[1].CoverID {
		t.Fatalf("fallback cover was not assigned: %+v", tracks)
	}
	fallbackID := *tracks[0].CoverID
	if _, err := os.Stat(filepath.Join(root, "data", "covers", fallbackID)); err != nil {
		t.Fatal(err)
	}
	resolution, err := database.CoverResolution(ctx, store.AlbumID("Linkin Park", "Meteora"))
	if err != nil || resolution.Provider != "generated" || resolution.Status != "pending" {
		t.Fatalf("unexpected initial resolution: %+v, %v", resolution, err)
	}

	secondScan := []model.Track{tracks[0], tracks[1]}
	secondScan[0].CoverID, secondScan[1].CoverID = &fallbackID, &fallbackID
	if _, err := resolver.Publish(ctx, secondScan, database.PublishTracks); err != nil {
		t.Fatal(err)
	}
	resolution, err = database.CoverResolution(ctx, resolution.AlbumKey)
	if err != nil || resolution.Provider != "generated" {
		t.Fatalf("fallback became embedded on rescan: %+v, %v", resolution, err)
	}

	claimed, err := database.ClaimCoverResolution(ctx, time.Now())
	if err != nil {
		t.Fatal(err)
	}
	if err := resolver.resolve(ctx, claimed); err != nil {
		t.Fatal(err)
	}
	published, err := database.AllTracks(ctx)
	if err != nil {
		t.Fatal(err)
	}
	if len(published) != 2 || published[0].CoverID == nil || *published[0].CoverID == fallbackID ||
		*published[0].CoverID != *published[1].CoverID {
		t.Fatalf("external cover was not applied: %+v", published)
	}
	manifest, err := database.Manifest(ctx)
	if err != nil || manifest.Generation != 3 {
		t.Fatalf("cover update did not advance generation: %+v, %v", manifest, err)
	}
	resolution, err = database.CoverResolution(ctx, resolution.AlbumKey)
	if err != nil || resolution.Status != "found" || resolution.Provider != "fake" || resolution.Confidence < 80 {
		t.Fatalf("unexpected final resolution: %+v, %v", resolution, err)
	}
	stats, err := database.CoverStats(ctx)
	if err != nil || stats.External != 1 || stats.Generated != 0 || stats.Total != 1 {
		t.Fatalf("unexpected stats: %+v, %v", stats, err)
	}
}

func TestResolverRejectsWrongCandidate(t *testing.T) {
	ctx := context.Background()
	root := t.TempDir()
	database, err := store.Open(ctx, filepath.Join(root, "data"))
	if err != nil {
		t.Fatal(err)
	}
	defer database.Close()
	provider := fakeProvider{candidates: []Candidate{{
		Artist: "Another Artist", Album: "Another Album", URL: "http://example.invalid/image.jpg", Provider: "fake",
	}}}
	resolver := NewResolver(database, NewImageStore(filepath.Join(root, "data"), database),
		NewDownloader(time.Second, 1<<20, true), []Provider{provider}, root,
		Config{Fallback: true, RequestTimeout: time.Second})
	tracks := []model.Track{{ID: "1", Path: "Artist/Album/01.flac", Artist: "Artist", Album: "Album", Title: "Song"}}
	if _, err := resolver.Publish(ctx, tracks, database.PublishTracks); err != nil {
		t.Fatal(err)
	}
	fallbackID := *tracks[0].CoverID
	claimed, err := database.ClaimCoverResolution(ctx, time.Now())
	if err != nil {
		t.Fatal(err)
	}
	if err := resolver.resolve(ctx, claimed); err != nil {
		t.Fatal(err)
	}
	resolution, err := database.CoverResolution(ctx, claimed.AlbumKey)
	if err != nil || resolution.Status != "not_found" || resolution.CoverID == nil || *resolution.CoverID != fallbackID {
		t.Fatalf("wrong candidate was not safely rejected: %+v, %v", resolution, err)
	}
}

func TestCandidateScore(t *testing.T) {
	query := Query{Artist: "Linkin Park", Album: "Meteora", Title: "Numb"}
	exact := candidateScore(query, Candidate{Artist: "LINKIN PARK", Album: "Meteora", Title: "Numb"})
	wrong := candidateScore(query, Candidate{Artist: "Linkin Park Tribute", Album: "Other"})
	if exact != 100 || wrong >= 60 {
		t.Fatalf("unexpected scores: exact=%d wrong=%d", exact, wrong)
	}
}

func TestDownloaderRejectsLocalAddress(t *testing.T) {
	downloader := NewDownloader(time.Second, 1<<20, false)
	if _, err := downloader.Download(context.Background(), "http://127.0.0.1/image.jpg"); err == nil {
		t.Fatal("local address was accepted")
	}
}

func testImage(t *testing.T) []byte {
	t.Helper()
	picture := image.NewRGBA(image.Rect(0, 0, 128, 128))
	for y := 0; y < 128; y++ {
		for x := 0; x < 128; x++ {
			picture.Set(x, y, color.RGBA{R: uint8(x), G: uint8(y), B: 90, A: 255})
		}
	}
	var encoded bytes.Buffer
	if err := png.Encode(&encoded, picture); err != nil {
		t.Fatal(err)
	}
	return encoded.Bytes()
}

func TestResolverReviewAndManualSelection(t *testing.T) {
	ctx := context.Background()
	root := t.TempDir()
	database, err := store.Open(ctx, filepath.Join(root, "data"))
	if err != nil {
		t.Fatal(err)
	}
	defer database.Close()
	imageServer := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		_, _ = w.Write(testImage(t))
	}))
	defer imageServer.Close()
	provider := fakeProvider{candidates: []Candidate{{
		Artist: "Linkin Park", Album: "Hybrid", URL: imageServer.URL,
		ExternalID: "review-release", Provider: "fake",
	}}}
	resolver := NewResolver(database, NewImageStore(filepath.Join(root, "data"), database),
		NewDownloader(2*time.Second, 2<<20, true), []Provider{provider}, root,
		Config{Fallback: true, RequestTimeout: 2 * time.Second})
	tracks := []model.Track{{ID: "1", Path: "Linkin Park/Hybrid Theory/01.flac", Artist: "Linkin Park", Album: "Hybrid Theory", Title: "Papercut"}}
	if _, err := resolver.Publish(ctx, tracks, database.PublishTracks); err != nil {
		t.Fatal(err)
	}
	claimed, err := database.ClaimCoverResolution(ctx, time.Now())
	if err != nil {
		t.Fatal(err)
	}
	if err := resolver.resolve(ctx, claimed); err != nil {
		t.Fatal(err)
	}
	reviews, err := resolver.Reviews(ctx)
	if err != nil || len(reviews) != 1 || len(reviews[0].Candidates) != 1 {
		t.Fatalf("unexpected reviews: %+v, %v", reviews, err)
	}
	candidate := reviews[0].Candidates[0]
	if candidate.Confidence != 60 {
		t.Fatalf("unexpected candidate confidence: %+v", candidate)
	}
	if _, err := resolver.PreviewCandidate(ctx, candidate.ID); err != nil {
		t.Fatal(err)
	}
	selected, err := resolver.SelectCandidate(ctx, candidate.ID)
	if err != nil || selected.Status != "manual" || selected.Confidence != 100 || selected.CoverID == nil {
		t.Fatalf("manual selection: %+v, %v", selected, err)
	}
	published, err := database.AllTracks(ctx)
	if err != nil || len(published) != 1 || published[0].CoverID == nil || *published[0].CoverID != *selected.CoverID {
		t.Fatalf("selected cover not applied: %+v, %v", published, err)
	}
	if _, err := resolver.Publish(ctx, published, database.PublishTracks); err != nil {
		t.Fatal(err)
	}
	preserved, err := database.CoverResolution(ctx, selected.AlbumKey)
	if err != nil || preserved.Status != "manual" || *preserved.CoverID != *selected.CoverID {
		t.Fatalf("manual cover not preserved: %+v, %v", preserved, err)
	}
	reviews, err = resolver.Reviews(ctx)
	if err != nil || len(reviews) != 0 {
		t.Fatalf("resolved review remained: %+v, %v", reviews, err)
	}
}
