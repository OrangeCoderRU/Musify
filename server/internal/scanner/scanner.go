package scanner

import (
	"context"
	"crypto/sha256"
	"encoding/binary"
	"encoding/hex"
	"fmt"
	"io"
	"io/fs"
	"log"
	"math"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/dhowden/tag"

	"musify/internal/covers"
	"musify/internal/model"
	"musify/internal/store"
)

type Scanner struct {
	musicDir string
	dataDir  string
	store    *store.Store
	resolver *covers.Resolver
	mu       sync.Mutex
	statusMu sync.RWMutex
	status   model.ScanStatus
}

func New(musicDir, dataDir string, store *store.Store, resolvers ...*covers.Resolver) *Scanner {
	scanner := &Scanner{musicDir: musicDir, dataDir: dataDir, store: store}
	if len(resolvers) > 0 {
		scanner.resolver = resolvers[0]
	}
	return scanner
}

func (s *Scanner) Scan(ctx context.Context, forceHash bool) (int, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.beginScan()
	return s.finishScan(ctx, forceHash)
}

func (s *Scanner) StartScan() bool {
	if !s.mu.TryLock() {
		return false
	}
	s.beginScan()
	go func() {
		defer s.mu.Unlock()
		ctx, cancel := context.WithTimeout(context.Background(), 2*time.Hour)
		defer cancel()
		_, _ = s.finishScan(ctx, false)
	}()
	return true
}

func (s *Scanner) Status() model.ScanStatus {
	s.statusMu.RLock()
	defer s.statusMu.RUnlock()
	return s.status
}

func (s *Scanner) beginScan() {
	startedAt := time.Now().UTC()
	s.statusMu.Lock()
	s.status = model.ScanStatus{Running: true, StartedAt: &startedAt, LastGeneration: s.status.LastGeneration}
	s.statusMu.Unlock()
}

func (s *Scanner) finishScan(ctx context.Context, forceHash bool) (int, error) {
	generation, err := s.scanLocked(ctx, forceHash)
	finishedAt := time.Now().UTC()
	s.statusMu.Lock()
	s.status.Running = false
	s.status.FinishedAt = &finishedAt
	if s.status.StartedAt != nil {
		s.status.DurationMS = finishedAt.Sub(*s.status.StartedAt).Milliseconds()
	}
	if err != nil {
		s.status.Error = err.Error()
		log.Printf("scan failed: %v", err)
	} else {
		s.status.LastGeneration = generation
		log.Printf("scan published generation %d", generation)
	}
	s.statusMu.Unlock()
	return generation, err
}

func (s *Scanner) setProcessedTracks(count int) {
	s.statusMu.Lock()
	s.status.ProcessedTracks = count
	s.statusMu.Unlock()
}

func (s *Scanner) VerifyHashes(ctx context.Context) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	tracks, err := s.store.AllTracks(ctx)
	if err != nil {
		return err
	}
	for _, track := range tracks {
		hash, err := fileSHA256(filepath.Join(s.musicDir, filepath.FromSlash(track.Path)))
		if err != nil || hash != track.SHA256 {
			_, err = s.scanLocked(ctx, true)
			return err
		}
	}
	return nil
}

func (s *Scanner) scanLocked(ctx context.Context, forceHash bool) (int, error) {
	existingTracks, err := s.store.AllTracks(ctx)
	if err != nil {
		return 0, err
	}
	s.statusMu.Lock()
	s.status.ExistingTracks = len(existingTracks)
	s.status.ProcessedTracks = 0
	s.statusMu.Unlock()
	existing := make(map[string]model.Track, len(existingTracks))
	for _, track := range existingTracks {
		existing[track.Path] = track
	}
	tracks := make([]model.Track, 0)
	err = filepath.WalkDir(s.musicDir, func(path string, entry fs.DirEntry, walkErr error) error {
		if walkErr != nil {
			return walkErr
		}
		if err := ctx.Err(); err != nil {
			return err
		}
		if entry.Type()&os.ModeSymlink != 0 {
			if entry.IsDir() {
				return filepath.SkipDir
			}
			return nil
		}
		if entry.IsDir() {
			return nil
		}
		format := strings.ToLower(strings.TrimPrefix(filepath.Ext(entry.Name()), "."))
		if !supported(format) {
			return nil
		}
		relative, err := filepath.Rel(s.musicDir, path)
		if err != nil {
			return err
		}
		relative = filepath.ToSlash(relative)
		info, err := entry.Info()
		if err != nil {
			return err
		}
		modifiedAt := info.ModTime().UTC().Format(time.RFC3339Nano)
		if previous, ok := existing[relative]; ok && !forceHash && previous.Size == info.Size() &&
			previous.ModifiedAt == modifiedAt && previous.DurationMS > 0 && s.coverExists(previous.CoverID) {
			tracks = append(tracks, previous)
			s.setProcessedTracks(len(tracks))
			return nil
		}
		track, err := s.readTrack(ctx, path, relative, info, format)
		if err != nil {
			return fmt.Errorf("scan %s: %w", relative, err)
		}
		tracks = append(tracks, track)
		s.setProcessedTracks(len(tracks))
		return nil
	})
	if err != nil {
		return 0, err
	}
	sort.Slice(tracks, func(i, j int) bool { return tracks[i].Path < tracks[j].Path })
	if s.resolver != nil {
		return s.resolver.Publish(ctx, tracks, s.store.PublishTracks)
	}
	return s.store.PublishTracks(ctx, tracks)
}

func (s *Scanner) readTrack(ctx context.Context, path, relative string, info fs.FileInfo, format string) (model.Track, error) {
	hash, err := fileSHA256(path)
	if err != nil {
		return model.Track{}, err
	}
	file, err := os.Open(path)
	if err != nil {
		return model.Track{}, err
	}
	defer file.Close()
	metadata, metadataErr := tag.ReadFrom(file)

	title := strings.TrimSuffix(filepath.Base(path), filepath.Ext(path))
	artist := filepath.Base(filepath.Dir(filepath.Dir(path)))
	album := filepath.Base(filepath.Dir(path))
	var albumArtist *string
	trackNumber := leadingNumber(title)
	discNumber := 1
	var coverID *string
	if metadataErr == nil {
		if metadata.Title() != "" {
			title = metadata.Title()
		}
		if metadata.Artist() != "" {
			artist = metadata.Artist()
		}
		if metadata.Album() != "" {
			album = metadata.Album()
		}
		if metadata.AlbumArtist() != "" {
			value := metadata.AlbumArtist()
			albumArtist = &value
		}
		if number, _ := metadata.Track(); number > 0 {
			trackNumber = number
		}
		if number, _ := metadata.Disc(); number > 0 {
			discNumber = number
		}
		if picture := metadata.Picture(); picture != nil && len(picture.Data) > 0 {
			id, err := s.writeCover(picture.Data)
			if err != nil {
				return model.Track{}, err
			}
			coverID = &id
		}
	}
	duration, err := audioDuration(ctx, path, format)
	if err != nil {
		return model.Track{}, fmt.Errorf("read duration: %w", err)
	}
	return model.Track{
		ID: trackID(relative), Path: relative, Size: info.Size(), ModifiedAt: info.ModTime().UTC().Format(time.RFC3339Nano),
		SHA256: hash, Title: title, Artist: artist, Album: album, AlbumArtist: albumArtist,
		TrackNumber: trackNumber, DiscNumber: discNumber, DurationMS: duration, CoverID: coverID, Format: format,
	}, nil
}

func (s *Scanner) writeCover(data []byte) (string, error) {
	hash := sha256.Sum256(data)
	id := hex.EncodeToString(hash[:])
	directory := filepath.Join(s.dataDir, "covers")
	if err := os.MkdirAll(directory, 0700); err != nil {
		return "", err
	}
	target := filepath.Join(directory, id)
	if _, err := os.Stat(target); err == nil {
		return id, nil
	}
	temporary, err := os.CreateTemp(directory, "cover-*.partial")
	if err != nil {
		return "", err
	}
	name := temporary.Name()
	defer os.Remove(name)
	if err := temporary.Chmod(0600); err != nil {
		temporary.Close()
		return "", err
	}
	if _, err := temporary.Write(data); err != nil {
		temporary.Close()
		return "", err
	}
	if err := temporary.Close(); err != nil {
		return "", err
	}
	if err := os.Rename(name, target); err != nil && !fileExists(target) {
		return "", err
	}
	return id, nil
}

func (s *Scanner) coverExists(id *string) bool {
	return id == nil || fileExists(filepath.Join(s.dataDir, "covers", *id))
}

func fileSHA256(path string) (string, error) {
	file, err := os.Open(path)
	if err != nil {
		return "", err
	}
	defer file.Close()
	hash := sha256.New()
	if _, err := io.Copy(hash, file); err != nil {
		return "", err
	}
	return hex.EncodeToString(hash.Sum(nil)), nil
}

func trackID(path string) string {
	hash := sha256.Sum256([]byte(path))
	return hex.EncodeToString(hash[:16])
}

func supported(format string) bool {
	switch format {
	case "flac", "mp3", "aac", "m4a", "mp4", "ogg", "opus", "wav":
		return true
	default:
		return false
	}
}

func leadingNumber(value string) int {
	end := 0
	for end < len(value) && value[end] >= '0' && value[end] <= '9' {
		end++
	}
	number, _ := strconv.Atoi(value[:end])
	return number
}

func audioDuration(ctx context.Context, path, format string) (int64, error) {
	if format == "wav" {
		return wavDuration(path)
	}
	output, err := exec.CommandContext(ctx, "ffprobe",
		"-v", "error",
		"-show_entries", "format=duration",
		"-of", "default=noprint_wrappers=1:nokey=1",
		path,
	).Output()
	if err != nil {
		return 0, err
	}
	return parseProbeDuration(string(output))
}

func parseProbeDuration(value string) (int64, error) {
	seconds, err := strconv.ParseFloat(strings.TrimSpace(value), 64)
	if err != nil || math.IsNaN(seconds) || math.IsInf(seconds, 0) || seconds <= 0 {
		return 0, fmt.Errorf("invalid duration %q", strings.TrimSpace(value))
	}
	milliseconds := int64(math.Round(seconds * 1000))
	if milliseconds <= 0 {
		return 0, fmt.Errorf("invalid duration %q", strings.TrimSpace(value))
	}
	return milliseconds, nil
}

func wavDuration(path string) (int64, error) {
	file, err := os.Open(path)
	if err != nil {
		return 0, err
	}
	defer file.Close()
	header := make([]byte, 12)
	if _, err := io.ReadFull(file, header); err != nil || string(header[:4]) != "RIFF" || string(header[8:]) != "WAVE" {
		return 0, fmt.Errorf("invalid wav")
	}
	var byteRate uint32
	for {
		chunkHeader := make([]byte, 8)
		if _, err := io.ReadFull(file, chunkHeader); err != nil {
			return 0, err
		}
		size := binary.LittleEndian.Uint32(chunkHeader[4:])
		switch string(chunkHeader[:4]) {
		case "fmt ":
			data := make([]byte, size)
			if _, err := io.ReadFull(file, data); err != nil {
				return 0, err
			}
			if len(data) >= 16 {
				byteRate = binary.LittleEndian.Uint32(data[8:12])
			}
		case "data":
			if byteRate == 0 {
				return 0, fmt.Errorf("missing wav fmt chunk")
			}
			return int64(size) * 1000 / int64(byteRate), nil
		default:
			if _, err := file.Seek(int64(size)+int64(size%2), io.SeekCurrent); err != nil {
				return 0, err
			}
		}
	}
}

func fileExists(path string) bool {
	info, err := os.Stat(path)
	return err == nil && !info.IsDir()
}
