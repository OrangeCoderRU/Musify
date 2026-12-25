package store

import (
	"context"
	"path/filepath"
	"reflect"
	"testing"

	"musify/internal/model"
)

func TestStorageStatsArtistDirectories(t *testing.T) {
	ctx := context.Background()
	database, err := Open(ctx, filepath.Join(t.TempDir(), "data"))
	if err != nil {
		t.Fatal(err)
	}
	defer database.Close()
	tracks := []model.Track{
		{ID: "1", Path: "Artist/First/01.flac", Title: "One", Artist: "Artist", Album: "First", Format: "flac", Size: 100},
		{ID: "2", Path: "Artist/First/02.flac", Title: "Two", Artist: "Artist", Album: "First", Format: "flac", Size: 200},
		{ID: "3", Path: "Artist/Second/01.flac", Title: "Three", Artist: "Artist", Album: "Second", Format: "flac", Size: 300},
	}
	if _, err := database.PublishTracks(ctx, tracks); err != nil {
		t.Fatal(err)
	}
	stats, err := database.StorageStats(ctx)
	if err != nil {
		t.Fatal(err)
	}
	if len(stats.Artists) != 1 {
		t.Fatalf("artists: %+v", stats.Artists)
	}
	artist := stats.Artists[0]
	if artist.TrackCount != 3 || artist.AlbumCount != 2 || artist.TotalBytes != 600 {
		t.Fatalf("unexpected artist stats: %+v", artist)
	}
	expected := []string{"Artist/First", "Artist/Second"}
	if !reflect.DeepEqual(artist.Directories, expected) {
		t.Fatalf("directories: %v; want %v", artist.Directories, expected)
	}
}
