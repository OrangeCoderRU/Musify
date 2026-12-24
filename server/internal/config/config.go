package config

import (
	"fmt"
	"os"
	"path/filepath"
)

type Config struct {
	Addr      string
	MusicDir  string
	DataDir   string
	JWTSecret string
	Username  string
	Password  string
	TLSCert   string
	TLSKey    string
}

func Load() (Config, error) {
	cfg := Config{
		Addr:      env("ADDR", ":8080"),
		MusicDir:  env("MUSIC_DIR", "./music"),
		DataDir:   env("DATA_DIR", "./data"),
		JWTSecret: os.Getenv("JWT_SECRET"),
		Username:  env("MUSIFY_USERNAME", "musify"),
		Password:  os.Getenv("MUSIFY_PASSWORD"),
		TLSCert:   os.Getenv("TLS_CERT_FILE"),
		TLSKey:    os.Getenv("TLS_KEY_FILE"),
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
