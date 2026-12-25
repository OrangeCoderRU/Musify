package main

import (
	"context"
	"errors"
	"log"
	"net/http"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	"musify/internal/api"
	"musify/internal/auth"
	"musify/internal/config"
	"musify/internal/covers"
	"musify/internal/scanner"
	"musify/internal/store"
)

func main() {
	cfg, err := config.Load()
	if err != nil {
		log.Fatal(err)
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	database, err := store.Open(ctx, cfg.DataDir)
	if err != nil {
		log.Fatal(err)
	}
	defer database.Close()
	authService, err := auth.NewService(ctx, database, cfg.JWTSecret, cfg.Username, cfg.Password)
	if err != nil {
		log.Fatal(err)
	}
	coverDownloader := covers.NewDownloader(cfg.CoverRequestTimeout, cfg.CoverMaxBytes, false)
	coverProviders := make([]covers.Provider, 0)
	for _, name := range strings.Split(cfg.CoverProviders, ",") {
		switch strings.ToLower(strings.TrimSpace(name)) {
		case "musicbrainz":
			coverProviders = append(coverProviders, covers.NewMusicBrainz(coverDownloader.Client(), cfg.CoverUserAgent))
		case "itunes":
			coverProviders = append(coverProviders, covers.NewITunes(coverDownloader.Client()))
		case "web":
			if cfg.CoverWebAPIKey != "" {
				coverProviders = append(coverProviders, covers.NewBrave(coverDownloader.Client(), cfg.CoverWebEndpoint, cfg.CoverWebAPIKey))
			}
		case "":
		default:
			log.Printf("unknown cover provider %q", name)
		}
	}
	coverResolver := covers.NewResolver(database, covers.NewImageStore(cfg.DataDir, database), coverDownloader,
		coverProviders, cfg.MusicDir, covers.Config{
			Enabled: cfg.CoverFetchEnabled, Fallback: cfg.CoverFallback, MinScore: cfg.CoverMinScore,
			RequestTimeout: cfg.CoverRequestTimeout, RetryBase: time.Minute,
		})
	go coverResolver.Run(ctx)
	musicScanner := scanner.New(cfg.MusicDir, cfg.DataDir, database, coverResolver)
	scanCtx, cancelScan := context.WithTimeout(ctx, 2*time.Hour)
	generation, err := musicScanner.Scan(scanCtx, false)
	cancelScan()
	if err != nil {
		log.Printf("initial scan failed: %v", err)
	} else {
		log.Printf("initial scan published generation %d", generation)
	}

	apiServer := api.New(database, authService, musicScanner, cfg.MusicDir, cfg.DataDir, coverResolver)
	httpServer := &http.Server{
		Addr: cfg.Addr, Handler: apiServer.Handler(),
		ReadHeaderTimeout: 10 * time.Second, IdleTimeout: 90 * time.Second,
	}
	go backgroundScans(ctx, musicScanner)
	go func() {
		log.Printf("Musify server listening on %s", cfg.Addr)
		if cfg.TLSCert != "" && cfg.TLSKey != "" {
			err = httpServer.ListenAndServeTLS(cfg.TLSCert, cfg.TLSKey)
		} else {
			err = httpServer.ListenAndServe()
		}
		if err != nil && !errors.Is(err, http.ErrServerClosed) {
			log.Printf("HTTP server failed: %v", err)
			stop()
		}
	}()
	<-ctx.Done()
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if err := httpServer.Shutdown(shutdownCtx); err != nil {
		log.Printf("shutdown failed: %v", err)
	}
}

func backgroundScans(ctx context.Context, musicScanner *scanner.Scanner) {
	scanTicker := time.NewTicker(time.Hour)
	integrityTicker := time.NewTicker(24 * time.Hour)
	defer scanTicker.Stop()
	defer integrityTicker.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-scanTicker.C:
			musicScanner.StartScan()
		case <-integrityTicker.C:
			integrityCtx, cancel := context.WithTimeout(ctx, 2*time.Hour)
			if err := musicScanner.VerifyHashes(integrityCtx); err != nil {
				log.Printf("integrity check failed: %v", err)
			}
			cancel()
		}
	}
}
