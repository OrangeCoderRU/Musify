package config

import (
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"time"
)

type Config struct {
	Addr                string
	MusicDir            string
	DataDir             string
	JWTSecret           string
	Username            string
	Password            string
	TLSCert             string
	TLSKey              string
	CoverFetchEnabled   bool
	CoverProviders      string
	CoverWebEndpoint    string
	CoverWebAPIKey      string
	CoverUserAgent      string
	CoverRequestTimeout time.Duration
	CoverMaxBytes       int64
	CoverMinScore       int
	CoverFallback       bool
}

func Load() (Config, error) {
	cfg := Config{
		Addr:                env("ADDR", ":8080"),
		MusicDir:            env("MUSIC_DIR", "./music"),
		DataDir:             env("DATA_DIR", "./data"),
		JWTSecret:           os.Getenv("JWT_SECRET"),
		Username:            env("MUSIFY_USERNAME", "musify"),
		Password:            os.Getenv("MUSIFY_PASSWORD"),
		TLSCert:             os.Getenv("TLS_CERT_FILE"),
		TLSKey:              os.Getenv("TLS_KEY_FILE"),
		CoverFetchEnabled:   envBool("COVER_FETCH_ENABLED", true),
		CoverProviders:      env("COVER_PROVIDERS", "musicbrainz,itunes,web"),
		CoverWebEndpoint:    os.Getenv("COVER_WEB_SEARCH_ENDPOINT"),
		CoverWebAPIKey:      os.Getenv("COVER_WEB_SEARCH_API_KEY"),
		CoverUserAgent:      env("COVER_USER_AGENT", "Musify/1.0 (self-hosted)"),
		CoverRequestTimeout: envDuration("COVER_REQUEST_TIMEOUT", 10*time.Second),
		CoverMaxBytes:       int64(envInt("COVER_MAX_BYTES", 10<<20)),
		CoverMinScore:       envInt("COVER_MIN_SCORE", 80),
		CoverFallback:       envBool("COVER_FALLBACK_ENABLED", true),
	}
	if len(cfg.JWTSecret) < 32 {
		return cfg, fmt.Errorf("JWT_SECRET must contain at least 32 bytes")
	}
	if cfg.Password == "" {
		return cfg, fmt.Errorf("MUSIFY_PASSWORD is required for the initial user")
	}
	if (cfg.TLSCert == "") != (cfg.TLSKey == "") {
		return cfg, fmt.Errorf("TLS_CERT_FILE and TLS_KEY_FILE must be set together")
	}
	if cfg.CoverMinScore < 0 || cfg.CoverMinScore > 100 {
		return cfg, fmt.Errorf("COVER_MIN_SCORE must be between 0 and 100")
	}
	if cfg.CoverMaxBytes <= 0 || cfg.CoverRequestTimeout <= 0 {
		return cfg, fmt.Errorf("cover size and timeout limits must be positive")
	}
	var err error
	cfg.MusicDir, err = filepath.Abs(cfg.MusicDir)
	if err != nil {
		return cfg, err
	}
	cfg.DataDir, err = filepath.Abs(cfg.DataDir)
	if err != nil {
		return cfg, err
	}
	if err := os.MkdirAll(cfg.DataDir, 0700); err != nil {
		return cfg, err
	}
	return cfg, nil
}

func env(key, fallback string) string {
	if value := os.Getenv(key); value != "" {
		return value
	}
	return fallback
}

func envBool(key string, fallback bool) bool {
	value := os.Getenv(key)
	if value == "" {
		return fallback
	}
	parsed, err := strconv.ParseBool(value)
	if err != nil {
		return fallback
	}
	return parsed
}

func envInt(key string, fallback int) int {
	value := os.Getenv(key)
	if value == "" {
		return fallback
	}
	parsed, err := strconv.Atoi(value)
	if err != nil {
		return fallback
	}
	return parsed
}

func envDuration(key string, fallback time.Duration) time.Duration {
	value := os.Getenv(key)
	if value == "" {
		return fallback
	}
	parsed, err := time.ParseDuration(value)
	if err != nil {
		return fallback
	}
	return parsed
}
