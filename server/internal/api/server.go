package api

import (
	"database/sql"
	"embed"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io/fs"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"

	"golang.org/x/time/rate"

	"musify/internal/auth"
	"musify/internal/covers"
	"musify/internal/model"
	"musify/internal/scanner"
	"musify/internal/store"
)

//go:embed web/*
var webFiles embed.FS

type Server struct {
	store    *store.Store
	auth     *auth.Service
	scanner  *scanner.Scanner
	covers   *covers.Resolver
	musicDir string
	dataDir  string
	limiters map[string]*rate.Limiter
	mu       sync.Mutex
}

func New(store *store.Store, auth *auth.Service, scanner *scanner.Scanner, musicDir, dataDir string, resolvers ...*covers.Resolver) *Server {
	server := &Server{
		store: store, auth: auth, scanner: scanner, musicDir: musicDir, dataDir: dataDir,
		limiters: make(map[string]*rate.Limiter),
	}
	if len(resolvers) > 0 {
		server.covers = resolvers[0]
	}
	return server
}

func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /health", func(w http.ResponseWriter, _ *http.Request) {
		writeJSON(w, http.StatusOK, map[string]string{"status": "ok"})
	})
	mux.HandleFunc("POST /v1/auth/login", s.login)
	mux.HandleFunc("POST /v1/auth/refresh", s.refresh)
	mux.HandleFunc("POST /v1/auth/logout", s.requireAuth(s.logout))
	mux.HandleFunc("GET /v1/library/artists", s.requireAuth(s.artists))
	mux.HandleFunc("GET /v1/library/albums", s.requireAuth(s.albums))
	mux.HandleFunc("GET /v1/library/tracks", s.requireAuth(s.tracks))
	mux.HandleFunc("GET /v1/library/albums/{id}", s.requireAuth(s.album))
	mux.HandleFunc("GET /v1/sync/manifest", s.requireAuth(s.manifest))
	mux.HandleFunc("GET /v1/storage", s.requireAuth(s.storage))
	mux.HandleFunc("GET /v1/sync/status", s.requireAuth(s.scanStatus))
	mux.HandleFunc("POST /v1/sync/rescan", s.requireAuth(s.rescan))
	mux.HandleFunc("GET /v1/covers/status", s.requireAuth(s.coverStatus))
	mux.HandleFunc("GET /v1/covers/review", s.requireAuth(s.coverReviews))
	mux.HandleFunc("GET /v1/covers/candidates/{id}/image", s.requireAuth(s.candidateCover))
	mux.HandleFunc("POST /v1/covers/candidates/{id}/select", s.requireAuth(s.selectCandidate))
	mux.HandleFunc("POST /v1/covers/retry", s.requireAuth(s.retryCovers))
	mux.HandleFunc("GET /v1/covers/{id}", s.requireAuth(s.cover))
	mux.HandleFunc("GET /v1/media/{id}", s.requireAuth(s.media))
	mux.HandleFunc("HEAD /v1/media/{id}", s.requireAuth(s.media))
	frontend, err := fs.Sub(webFiles, "web")
	if err != nil {
		panic(err)
	}
	files := http.FileServer(http.FS(frontend))
	mux.Handle("GET /", http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-cache")
		w.Header().Set("Content-Security-Policy", "default-src 'self'; connect-src 'self'; img-src 'self' data: blob:; frame-ancestors 'none'; base-uri 'none'")
		w.Header().Set("Referrer-Policy", "no-referrer")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("X-Frame-Options", "DENY")
		files.ServeHTTP(w, r)
	}))
	return mux
}

func (s *Server) login(w http.ResponseWriter, r *http.Request) {
	if !s.loginAllowed(r.RemoteAddr) {
		writeError(w, http.StatusTooManyRequests, "too many login attempts")
		return
	}
	var request model.LoginRequest
	if !decodeJSON(w, r, &request) {
		return
	}
	tokens, err := s.auth.Login(r.Context(), request.Username, request.Password)
	if err != nil {
		writeError(w, http.StatusUnauthorized, "invalid credentials")
		return
	}
	writeJSON(w, http.StatusOK, tokens)
}

func (s *Server) refresh(w http.ResponseWriter, r *http.Request) {
	var request model.RefreshRequest
	if !decodeJSON(w, r, &request) {
		return
	}
	tokens, err := s.auth.Refresh(r.Context(), request.RefreshToken)
	if err != nil {
		writeError(w, http.StatusUnauthorized, "invalid refresh token")
		return
	}
	writeJSON(w, http.StatusOK, tokens)
}

func (s *Server) logout(w http.ResponseWriter, r *http.Request) {
	if err := s.auth.Logout(r.Context()); err != nil {
		writeError(w, http.StatusInternalServerError, "logout failed")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) artists(w http.ResponseWriter, r *http.Request) {
	result, err := s.store.Artists(r.Context())
	s.respond(w, result, err)
}

func (s *Server) albums(w http.ResponseWriter, r *http.Request) {
	result, err := s.store.Albums(r.Context())
	s.respond(w, result, err)
}

func (s *Server) tracks(w http.ResponseWriter, r *http.Request) {
	result, err := s.store.TracksPage(r.Context(), r.URL.Query().Get("query"), r.URL.Query().Get("cursor"))
	if err != nil && strings.Contains(err.Error(), "invalid cursor") {
		writeError(w, http.StatusBadRequest, "invalid cursor")
		return
	}
	s.respond(w, result, err)
}

func (s *Server) album(w http.ResponseWriter, r *http.Request) {
	result, err := s.store.AlbumByID(r.Context(), r.PathValue("id"))
	s.respond(w, result, err)
}

func (s *Server) manifest(w http.ResponseWriter, r *http.Request) {
	result, err := s.store.Manifest(r.Context())
	s.respond(w, result, err)
}

func (s *Server) storage(w http.ResponseWriter, r *http.Request) {
	stats, err := s.store.StorageStats(r.Context())
	stats.Directory = s.musicDir
	s.respond(w, stats, err)
}

func (s *Server) scanStatus(w http.ResponseWriter, _ *http.Request) {
	writeJSON(w, http.StatusOK, s.scanner.Status())
}

func (s *Server) rescan(w http.ResponseWriter, _ *http.Request) {
	if s.scanner.StartScan() {
		writeJSON(w, http.StatusAccepted, s.scanner.Status())
	} else {
		writeJSON(w, http.StatusOK, s.scanner.Status())
	}
}

func (s *Server) coverReviews(w http.ResponseWriter, r *http.Request) {
	if s.covers == nil {
		writeJSON(w, http.StatusOK, []model.CoverReview{})
		return
	}
	reviews, err := s.covers.Reviews(r.Context())
	s.respond(w, reviews, err)
}

func (s *Server) candidateCover(w http.ResponseWriter, r *http.Request) {
	if s.covers == nil {
		writeError(w, http.StatusNotFound, "cover candidate not found")
		return
	}
	id, err := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err != nil || id <= 0 {
		writeError(w, http.StatusBadRequest, "invalid candidate id")
		return
	}
	coverID, err := s.covers.PreviewCandidate(r.Context(), id)
	if errors.Is(err, sql.ErrNoRows) {
		writeError(w, http.StatusNotFound, "cover candidate not found")
		return
	}
	if err != nil {
		writeError(w, http.StatusBadGateway, "cannot download cover candidate")
		return
	}
	data, err := os.ReadFile(filepath.Join(s.dataDir, "covers", coverID))
	if err != nil {
		writeError(w, http.StatusNotFound, "cover candidate image not found")
		return
	}
	w.Header().Set("Content-Type", http.DetectContentType(data))
	w.Header().Set("Cache-Control", "private, no-cache")
	w.Header().Set("Content-Length", strconv.Itoa(len(data)))
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(data)
}

func (s *Server) selectCandidate(w http.ResponseWriter, r *http.Request) {
	if s.covers == nil {
		writeError(w, http.StatusNotFound, "cover candidate not found")
		return
	}
	id, err := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err != nil || id <= 0 {
		writeError(w, http.StatusBadRequest, "invalid candidate id")
		return
	}
	resolution, err := s.covers.SelectCandidate(r.Context(), id)
	if errors.Is(err, sql.ErrNoRows) {
		writeError(w, http.StatusNotFound, "cover candidate not found")
		return
	}
	if err != nil && strings.Contains(err.Error(), "not awaiting review") {
		writeError(w, http.StatusConflict, err.Error())
		return
	}
	if err != nil {
		writeError(w, http.StatusBadGateway, "cannot select cover candidate")
		return
	}
	writeJSON(w, http.StatusOK, resolution)
}

func (s *Server) coverStatus(w http.ResponseWriter, r *http.Request) {
	if s.covers == nil {
		writeJSON(w, http.StatusOK, model.CoverStats{})
		return
	}
	stats, err := s.covers.Stats(r.Context())
	s.respond(w, stats, err)
}

func (s *Server) retryCovers(w http.ResponseWriter, r *http.Request) {
	if s.covers == nil {
		writeJSON(w, http.StatusOK, model.CoverStats{})
		return
	}
	if err := s.covers.RetryFailed(r.Context()); err != nil {
		writeError(w, http.StatusInternalServerError, "cannot retry cover search")
		return
	}
	stats, err := s.covers.Stats(r.Context())
	s.respond(w, stats, err)
}

func (s *Server) cover(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	decoded, err := hex.DecodeString(id)
	if err != nil || len(decoded) != sha256Size {
		writeError(w, http.StatusBadRequest, "invalid cover id")
		return
	}
	path := filepath.Join(s.dataDir, "covers", id)
	data, err := os.ReadFile(path)
	if err != nil {
		writeError(w, http.StatusNotFound, "cover not found")
		return
	}
	w.Header().Set("Content-Type", http.DetectContentType(data))
	w.Header().Set("Cache-Control", "private, max-age=31536000, immutable")
	w.Header().Set("ETag", `"`+id+`"`)
	w.Header().Set("Content-Length", strconv.Itoa(len(data)))
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(data)
}

const sha256Size = 32

func (s *Server) media(w http.ResponseWriter, r *http.Request) {
	track, err := s.store.TrackByID(r.Context(), r.PathValue("id"))
	if errors.Is(err, sql.ErrNoRows) {
		writeError(w, http.StatusNotFound, "track not found")
		return
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "cannot read track")
		return
	}
	if expected := r.URL.Query().Get("sha256"); expected != "" && !strings.EqualFold(expected, track.SHA256) {
		writeError(w, http.StatusConflict, "track changed")
		return
	}
	path := filepath.Join(s.musicDir, filepath.FromSlash(track.Path))
	file, err := os.Open(path)
	if err != nil {
		writeError(w, http.StatusNotFound, "media file not found")
		return
	}
	defer file.Close()
	info, err := file.Stat()
	if err != nil || info.Size() != track.Size ||
		info.ModTime().UTC().Format(time.RFC3339Nano) != track.ModifiedAt {
		writeError(w, http.StatusConflict, "media file changed")
		return
	}
	modified, _ := time.Parse(time.RFC3339Nano, track.ModifiedAt)
	w.Header().Set("ETag", `"sha256:`+track.SHA256+`"`)
	w.Header().Set("Accept-Ranges", "bytes")
	w.Header().Set("Cache-Control", "private, no-cache")
	http.ServeContent(w, r, track.Title+"."+track.Format, modified, file)
}

func (s *Server) requireAuth(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		token := strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer ")
		if token == r.Header.Get("Authorization") || s.auth.ValidateAccess(token) != nil {
			w.Header().Set("WWW-Authenticate", "Bearer")
			writeError(w, http.StatusUnauthorized, "unauthorized")
			return
		}
		next(w, r)
	}
}

func (s *Server) respond(w http.ResponseWriter, value any, err error) {
	if errors.Is(err, sql.ErrNoRows) {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "internal error")
		return
	}
	writeJSON(w, http.StatusOK, value)
}

func (s *Server) loginAllowed(remote string) bool {
	host, _, err := net.SplitHostPort(remote)
	if err != nil {
		host = remote
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	limiter := s.limiters[host]
	if limiter == nil {
		limiter = rate.NewLimiter(rate.Every(12*time.Second), 5)
		s.limiters[host] = limiter
	}
	return limiter.Allow()
}

func decodeJSON(w http.ResponseWriter, r *http.Request, target any) bool {
	r.Body = http.MaxBytesReader(w, r.Body, 1<<20)
	decoder := json.NewDecoder(r.Body)
	decoder.DisallowUnknownFields()
	if err := decoder.Decode(target); err != nil {
		writeError(w, http.StatusBadRequest, "invalid JSON")
		return false
	}
	return true
}

func writeJSON(w http.ResponseWriter, status int, value any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(value)
}

func writeError(w http.ResponseWriter, status int, message string) {
	writeJSON(w, status, map[string]string{"error": message})
}
