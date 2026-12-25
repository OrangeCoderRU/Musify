package api_test

import (
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"musify/internal/api"
	"musify/internal/auth"
	"musify/internal/covers"
	"musify/internal/model"
	"musify/internal/scanner"
	"musify/internal/store"
)

func TestMusicAPI(t *testing.T) {
	ctx := context.Background()
	root := t.TempDir()
	musicDir := filepath.Join(root, "music")
	trackPath := filepath.Join(musicDir, "Artist", "Album", "01 - Test.wav")
	if err := os.MkdirAll(filepath.Dir(trackPath), 0700); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(trackPath, testWAV(8000), 0600); err != nil {
		t.Fatal(err)
	}
	database, err := store.Open(ctx, filepath.Join(root, "data"))
	if err != nil {
		t.Fatal(err)
	}
	defer database.Close()
	authService, err := auth.NewService(ctx, database, strings.Repeat("secret", 8), "user", "password")
	if err != nil {
		t.Fatal(err)
	}
	coverResolver := covers.NewResolver(database, covers.NewImageStore(filepath.Join(root, "data"), database),
		covers.NewDownloader(time.Second, 1<<20, true), nil, musicDir, covers.Config{Fallback: true})
	musicScanner := scanner.New(musicDir, filepath.Join(root, "data"), database, coverResolver)
	generation, err := musicScanner.Scan(ctx, false)
	if err != nil || generation != 1 {
		t.Fatalf("scan: generation=%d err=%v", generation, err)
	}
	handler := api.New(database, authService, musicScanner, musicDir, filepath.Join(root, "data"), coverResolver).Handler()

	response := httptest.NewRecorder()
	handler.ServeHTTP(response, httptest.NewRequest(http.MethodGet, "/", nil))
	if response.Code != http.StatusOK || !strings.Contains(response.Body.String(), `id="login-form"`) ||
		!strings.Contains(response.Body.String(), `id="albums-grid"`) ||
		!strings.Contains(response.Body.String(), `id="review-panel"`) {
		t.Fatalf("frontend: %d %s", response.Code, response.Body.String())
	}
	response = httptest.NewRecorder()
	handler.ServeHTTP(response, httptest.NewRequest(http.MethodGet, "/app.js", nil))
	if response.Code != http.StatusOK || !strings.Contains(response.Body.String(), "/v1/sync/status") ||
		!strings.Contains(response.Body.String(), "/v1/library/albums") ||
		!strings.Contains(response.Body.String(), "/v1/covers/review") {
		t.Fatalf("frontend script: %d", response.Code)
	}

	request := httptest.NewRequest(http.MethodGet, "/v1/sync/manifest", nil)
	response = httptest.NewRecorder()
	handler.ServeHTTP(response, request)
	if response.Code != http.StatusUnauthorized {
		t.Fatalf("manifest without token: %d", response.Code)
	}

	loginBody := bytes.NewBufferString(`{"username":"user","password":"password"}`)
	response = httptest.NewRecorder()
	handler.ServeHTTP(response, httptest.NewRequest(http.MethodPost, "/v1/auth/login", loginBody))
	if response.Code != http.StatusOK {
		t.Fatalf("login: %d %s", response.Code, response.Body.String())
	}
	var tokens model.LoginResponse
	if err := json.Unmarshal(response.Body.Bytes(), &tokens); err != nil {
		t.Fatal(err)
	}
	if tokens.ExpiresIn != 1200 || tokens.AccessToken == "" || tokens.RefreshToken == "" {
		t.Fatalf("invalid tokens: %+v", tokens)
	}

	manifest := getManifest(t, handler, tokens.AccessToken)
	if manifest.Generation != 1 || len(manifest.Tracks) != 1 {
		t.Fatalf("unexpected manifest: %+v", manifest)
	}
	track := manifest.Tracks[0]
	if track.Title != "01 - Test" || track.Artist != "Artist" || track.Album != "Album" ||
		track.DurationMS != 1000 || track.Format != "wav" || len(track.SHA256) != 64 || track.CoverID == nil {
		t.Fatalf("unexpected track: %+v", track)
	}

	response = httptest.NewRecorder()
	request = httptest.NewRequest(http.MethodGet, "/v1/covers/"+*track.CoverID, nil)
	request.Header.Set("Authorization", "Bearer "+tokens.AccessToken)
	handler.ServeHTTP(response, request)
	if response.Code != http.StatusOK || response.Header().Get("Content-Type") != "image/jpeg" ||
		!strings.Contains(response.Header().Get("Cache-Control"), "immutable") {
		t.Fatalf("generated cover: %d headers=%v", response.Code, response.Header())
	}

	response = httptest.NewRecorder()
	request = httptest.NewRequest(http.MethodGet, "/v1/covers/status", nil)
	request.Header.Set("Authorization", "Bearer "+tokens.AccessToken)
	handler.ServeHTTP(response, request)
	var coverStats model.CoverStats
	if err := json.Unmarshal(response.Body.Bytes(), &coverStats); err != nil {
		t.Fatal(err)
	}
	if response.Code != http.StatusOK || coverStats.Total != 1 || coverStats.Generated != 1 || coverStats.Pending != 1 {
		t.Fatalf("unexpected cover stats: %d %+v", response.Code, coverStats)
	}

	response = httptest.NewRecorder()
	request = httptest.NewRequest(http.MethodGet, "/v1/covers/review", nil)
	request.Header.Set("Authorization", "Bearer "+tokens.AccessToken)
	handler.ServeHTTP(response, request)
	if response.Code != http.StatusOK || strings.TrimSpace(response.Body.String()) != "[]" {
		t.Fatalf("cover reviews: %d %s", response.Code, response.Body.String())
	}

	response = httptest.NewRecorder()
	request = httptest.NewRequest(http.MethodGet, "/v1/storage", nil)
	request.Header.Set("Authorization", "Bearer "+tokens.AccessToken)
	handler.ServeHTTP(response, request)
	var storage model.StorageStats
	if err := json.Unmarshal(response.Body.Bytes(), &storage); err != nil {
		t.Fatal(err)
	}
	if response.Code != http.StatusOK || storage.TrackCount != 1 || storage.ArtistCount != 1 ||
		storage.AlbumCount != 1 || storage.TotalBytes != track.Size || storage.TotalDurationMS != 1000 ||
		storage.Generation != 1 || storage.Directory != musicDir || len(storage.Artists) != 1 ||
		storage.Artists[0].Name != "Artist" || storage.Artists[0].TrackCount != 1 ||
		storage.Artists[0].AlbumCount != 1 || storage.Artists[0].TotalBytes != track.Size ||
		len(storage.Artists[0].Directories) != 1 || storage.Artists[0].Directories[0] != "Artist/Album" || len(storage.Formats) != 1 {
		t.Fatalf("unexpected storage stats: %d %+v", response.Code, storage)
	}

	response = httptest.NewRecorder()
	request = httptest.NewRequest(http.MethodGet, "/v1/sync/status", nil)
	request.Header.Set("Authorization", "Bearer "+tokens.AccessToken)
	handler.ServeHTTP(response, request)
	var scanStatus model.ScanStatus
	if err := json.Unmarshal(response.Body.Bytes(), &scanStatus); err != nil {
		t.Fatal(err)
	}
	if scanStatus.Running || scanStatus.FinishedAt == nil || scanStatus.LastGeneration != 1 ||
		scanStatus.ProcessedTracks != 1 || scanStatus.Error != "" {
		t.Fatalf("unexpected initial scan status: %+v", scanStatus)
	}

	response = httptest.NewRecorder()
	request = httptest.NewRequest(http.MethodGet, "/v1/library/tracks?query=Artist", nil)
	request.Header.Set("Authorization", "Bearer "+tokens.AccessToken)
	handler.ServeHTTP(response, request)
	if response.Code != http.StatusOK || !strings.Contains(response.Body.String(), "01 - Test") {
		t.Fatalf("search: %d %s", response.Code, response.Body.String())
	}

	response = httptest.NewRecorder()
	request = httptest.NewRequest(http.MethodGet, "/v1/media/"+track.ID, nil)
	request.Header.Set("Authorization", "Bearer "+tokens.AccessToken)
	request.Header.Set("Range", "bytes=0-99")
	handler.ServeHTTP(response, request)
	if response.Code != http.StatusPartialContent || response.Body.Len() != 100 ||
		response.Header().Get("Content-Range") != fmt.Sprintf("bytes 0-99/%d", track.Size) {
		t.Fatalf("range: %d len=%d headers=%v", response.Code, response.Body.Len(), response.Header())
	}
	if response.Header().Get("ETag") != `"sha256:`+track.SHA256+`"` {
		t.Fatalf("wrong ETag: %s", response.Header().Get("ETag"))
	}

	response = httptest.NewRecorder()
	request = httptest.NewRequest(http.MethodHead, "/v1/media/"+track.ID, nil)
	request.Header.Set("Authorization", "Bearer "+tokens.AccessToken)
	handler.ServeHTTP(response, request)
	if response.Code != http.StatusOK || response.Header().Get("Content-Length") != fmt.Sprint(track.Size) {
		t.Fatalf("head: %d headers=%v", response.Code, response.Header())
	}

	response = httptest.NewRecorder()
	request = httptest.NewRequest(http.MethodGet, "/v1/media/"+track.ID+"?sha256=wrong", nil)
	request.Header.Set("Authorization", "Bearer "+tokens.AccessToken)
	handler.ServeHTTP(response, request)
	if response.Code != http.StatusConflict {
		t.Fatalf("stale media: %d", response.Code)
	}

	if err := os.RemoveAll(musicDir); err != nil {
		t.Fatal(err)
	}
	if _, err := musicScanner.Scan(ctx, false); err == nil {
		t.Fatal("scan of unavailable music directory must fail")
	}
	failedStatus := musicScanner.Status()
	if failedStatus.Running || failedStatus.Error == "" || failedStatus.LastGeneration != 1 {
		t.Fatalf("unexpected failed scan status: %+v", failedStatus)
	}
	manifest = getManifest(t, handler, tokens.AccessToken)
	if manifest.Generation != 1 || len(manifest.Tracks) != 1 {
		t.Fatal("failed scan replaced published manifest")
	}
	if err := os.MkdirAll(filepath.Dir(trackPath), 0700); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(trackPath, testWAV(8000), 0600); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(filepath.Dir(trackPath), "02 - Second.wav"), testWAV(16000), 0600); err != nil {
		t.Fatal(err)
	}
	generation, err = musicScanner.Scan(ctx, false)
	if err != nil || generation != 2 {
		t.Fatalf("successful rescan: generation=%d err=%v", generation, err)
	}
	manifest = getManifest(t, handler, tokens.AccessToken)
	if manifest.Generation != 2 || len(manifest.Tracks) != 2 {
		t.Fatal("successful scan did not publish a new generation")
	}

	response = httptest.NewRecorder()
	request = httptest.NewRequest(http.MethodPost, "/v1/sync/rescan", nil)
	request.Header.Set("Authorization", "Bearer "+tokens.AccessToken)
	handler.ServeHTTP(response, request)
	if response.Code != http.StatusAccepted {
		t.Fatalf("start background scan: %d %s", response.Code, response.Body.String())
	}
	deadline := time.Now().Add(5 * time.Second)
	for {
		response = httptest.NewRecorder()
		request = httptest.NewRequest(http.MethodGet, "/v1/sync/status", nil)
		request.Header.Set("Authorization", "Bearer "+tokens.AccessToken)
		handler.ServeHTTP(response, request)
		if err := json.Unmarshal(response.Body.Bytes(), &scanStatus); err != nil {
			t.Fatal(err)
		}
		if !scanStatus.Running {
			break
		}
		if time.Now().After(deadline) {
			t.Fatal("background scan did not finish")
		}
		time.Sleep(10 * time.Millisecond)
	}
	if scanStatus.Error != "" || scanStatus.LastGeneration != 3 || scanStatus.ProcessedTracks != 2 ||
		scanStatus.ExistingTracks != 2 || scanStatus.FinishedAt == nil {
		t.Fatalf("unexpected final scan status: %+v", scanStatus)
	}

	refreshBody := bytes.NewBufferString(`{"refreshToken":"` + tokens.RefreshToken + `"}`)
	response = httptest.NewRecorder()
	handler.ServeHTTP(response, httptest.NewRequest(http.MethodPost, "/v1/auth/refresh", refreshBody))
	if response.Code != http.StatusOK {
		t.Fatalf("refresh: %d %s", response.Code, response.Body.String())
	}
	var rotated model.LoginResponse
	if err := json.Unmarshal(response.Body.Bytes(), &rotated); err != nil {
		t.Fatal(err)
	}
	oldBody := bytes.NewBufferString(`{"refreshToken":"` + tokens.RefreshToken + `"}`)
	response = httptest.NewRecorder()
	handler.ServeHTTP(response, httptest.NewRequest(http.MethodPost, "/v1/auth/refresh", oldBody))
	if response.Code != http.StatusUnauthorized {
		t.Fatal("old refresh token was accepted after rotation")
	}

	response = httptest.NewRecorder()
	request = httptest.NewRequest(http.MethodPost, "/v1/auth/logout", nil)
	request.Header.Set("Authorization", "Bearer "+rotated.AccessToken)
	handler.ServeHTTP(response, request)
	if response.Code != http.StatusNoContent {
		t.Fatalf("logout: %d", response.Code)
	}
	newBody := bytes.NewBufferString(`{"refreshToken":"` + rotated.RefreshToken + `"}`)
	response = httptest.NewRecorder()
	handler.ServeHTTP(response, httptest.NewRequest(http.MethodPost, "/v1/auth/refresh", newBody))
	if response.Code != http.StatusUnauthorized {
		t.Fatal("refresh token remained valid after logout")
	}
}

func getManifest(t *testing.T, handler http.Handler, token string) model.Manifest {
	t.Helper()
	response := httptest.NewRecorder()
	request := httptest.NewRequest(http.MethodGet, "/v1/sync/manifest", nil)
	request.Header.Set("Authorization", "Bearer "+token)
	handler.ServeHTTP(response, request)
	if response.Code != http.StatusOK {
		t.Fatalf("manifest: %d %s", response.Code, response.Body.String())
	}
	var manifest model.Manifest
	if err := json.Unmarshal(response.Body.Bytes(), &manifest); err != nil {
		t.Fatal(err)
	}
	return manifest
}

func testWAV(dataSize int) []byte {
	data := make([]byte, dataSize)
	var buffer bytes.Buffer
	buffer.WriteString("RIFF")
	_ = binary.Write(&buffer, binary.LittleEndian, uint32(36+dataSize))
	buffer.WriteString("WAVEfmt ")
	_ = binary.Write(&buffer, binary.LittleEndian, uint32(16))
	_ = binary.Write(&buffer, binary.LittleEndian, uint16(1))
	_ = binary.Write(&buffer, binary.LittleEndian, uint16(1))
	_ = binary.Write(&buffer, binary.LittleEndian, uint32(8000))
	_ = binary.Write(&buffer, binary.LittleEndian, uint32(8000))
	_ = binary.Write(&buffer, binary.LittleEndian, uint16(1))
	_ = binary.Write(&buffer, binary.LittleEndian, uint16(8))
	buffer.WriteString("data")
	_ = binary.Write(&buffer, binary.LittleEndian, uint32(dataSize))
	buffer.Write(data)
	return buffer.Bytes()
}
