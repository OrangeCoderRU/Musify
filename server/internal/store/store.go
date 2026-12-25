package store

import (
	"context"
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"os"
	"path"
	"strconv"
	"strings"
	"time"

	_ "modernc.org/sqlite"

	"musify/internal/model"
)

type Store struct {
	db *sql.DB
}

type rowScanner interface {
	Scan(dest ...any) error
}

func Open(ctx context.Context, dataDir string) (*Store, error) {
	if err := os.MkdirAll(dataDir, 0700); err != nil {
		return nil, err
	}
	dsn := fmt.Sprintf("file:%s/musify.db?_pragma=busy_timeout(5000)&_pragma=journal_mode(WAL)&_pragma=foreign_keys(1)", dataDir)
	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(1)
	store := &Store{db: db}
	if err := store.migrate(ctx); err != nil {
		db.Close()
		return nil, err
	}
	return store, nil
}

func (s *Store) Close() error { return s.db.Close() }

func (s *Store) migrate(ctx context.Context) error {
	schema := `
	CREATE TABLE IF NOT EXISTS metadata (key TEXT PRIMARY KEY, value TEXT NOT NULL);
	INSERT INTO metadata(key, value) VALUES('generation', '0') ON CONFLICT DO NOTHING;
	CREATE TABLE IF NOT EXISTS users (
		id INTEGER PRIMARY KEY CHECK(id = 1), username TEXT UNIQUE NOT NULL, password_hash TEXT NOT NULL
	);
	CREATE TABLE IF NOT EXISTS refresh_tokens (
		token_hash TEXT PRIMARY KEY, expires_at INTEGER NOT NULL, created_at INTEGER NOT NULL
	);
	CREATE INDEX IF NOT EXISTS refresh_expiry ON refresh_tokens(expires_at);
	CREATE TABLE IF NOT EXISTS tracks (
		id TEXT PRIMARY KEY, path TEXT UNIQUE NOT NULL, size INTEGER NOT NULL,
		modified_at TEXT NOT NULL, sha256 TEXT NOT NULL, title TEXT NOT NULL,
		artist TEXT NOT NULL, album TEXT NOT NULL, album_artist TEXT,
		track_number INTEGER NOT NULL, disc_number INTEGER NOT NULL,
		duration_ms INTEGER NOT NULL, cover_id TEXT, format TEXT NOT NULL
	);
	CREATE INDEX IF NOT EXISTS tracks_artist ON tracks(artist);
	CREATE INDEX IF NOT EXISTS tracks_album ON tracks(album_artist, album);
	CREATE TABLE IF NOT EXISTS covers (
		id TEXT PRIMARY KEY, mime_type TEXT NOT NULL, width INTEGER NOT NULL,
		height INTEGER NOT NULL, byte_size INTEGER NOT NULL, source TEXT NOT NULL,
		source_url TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL
	);
	CREATE TABLE IF NOT EXISTS album_cover_resolution (
		album_key TEXT PRIMARY KEY, artist TEXT NOT NULL, album TEXT NOT NULL,
		title TEXT NOT NULL, query_hash TEXT NOT NULL, status TEXT NOT NULL,
		cover_id TEXT, provider TEXT NOT NULL DEFAULT '', external_id TEXT NOT NULL DEFAULT '',
		source_url TEXT NOT NULL DEFAULT '', confidence INTEGER NOT NULL DEFAULT 0,
		attempts INTEGER NOT NULL DEFAULT 0, next_retry_at INTEGER, last_error TEXT NOT NULL DEFAULT '',
		updated_at INTEGER NOT NULL
	);
	CREATE INDEX IF NOT EXISTS cover_resolution_retry ON album_cover_resolution(status, next_retry_at);
	CREATE TABLE IF NOT EXISTS cover_candidates (
		id INTEGER PRIMARY KEY AUTOINCREMENT, album_key TEXT NOT NULL,
		artist TEXT NOT NULL, album TEXT NOT NULL, title TEXT NOT NULL,
		image_url TEXT NOT NULL, source_url TEXT NOT NULL DEFAULT '',
		external_id TEXT NOT NULL DEFAULT '', provider TEXT NOT NULL,
		confidence INTEGER NOT NULL, position INTEGER NOT NULL,
		UNIQUE(album_key, image_url),
		FOREIGN KEY(album_key) REFERENCES album_cover_resolution(album_key) ON DELETE CASCADE
	);
	CREATE INDEX IF NOT EXISTS cover_candidates_album ON cover_candidates(album_key, position);
	`
	_, err := s.db.ExecContext(ctx, schema)
	return err
}

const trackColumns = `id, path, size, modified_at, sha256, title, artist, album,
	album_artist, track_number, disc_number, duration_ms, cover_id, format`

func scanTrack(row rowScanner) (model.Track, error) {
	var track model.Track
	err := row.Scan(
		&track.ID, &track.Path, &track.Size, &track.ModifiedAt, &track.SHA256,
		&track.Title, &track.Artist, &track.Album, &track.AlbumArtist,
		&track.TrackNumber, &track.DiscNumber, &track.DurationMS, &track.CoverID, &track.Format,
	)
	return track, err
}

func scanTracks(rows *sql.Rows) ([]model.Track, error) {
	defer rows.Close()
	tracks := make([]model.Track, 0)
	for rows.Next() {
		track, err := scanTrack(rows)
		if err != nil {
			return nil, err
		}
		tracks = append(tracks, track)
	}
	return tracks, rows.Err()
}

func (s *Store) AllTracks(ctx context.Context) ([]model.Track, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT `+trackColumns+` FROM tracks ORDER BY path`)
	if err != nil {
		return nil, err
	}
	return scanTracks(rows)
}

func (s *Store) TrackByID(ctx context.Context, id string) (model.Track, error) {
	row := s.db.QueryRowContext(ctx, `SELECT `+trackColumns+` FROM tracks WHERE id = ?`, id)
	return scanTrack(row)
}

func (s *Store) TracksPage(ctx context.Context, query, cursor string) (model.TracksResponse, error) {
	offset := 0
	if cursor != "" {
		parsed, err := strconv.Atoi(cursor)
		if err != nil || parsed < 0 {
			return model.TracksResponse{}, fmt.Errorf("invalid cursor")
		}
		offset = parsed
	}
	const limit = 100
	pattern := "%" + query + "%"
	rows, err := s.db.QueryContext(ctx, `SELECT `+trackColumns+` FROM tracks
		WHERE title LIKE ? OR artist LIKE ? OR album LIKE ?
		ORDER BY artist, album, disc_number, track_number, path LIMIT ? OFFSET ?`,
		pattern, pattern, pattern, limit+1, offset)
	if err != nil {
		return model.TracksResponse{}, err
	}
	tracks, err := scanTracks(rows)
	if err != nil {
		return model.TracksResponse{}, err
	}
	response := model.TracksResponse{Tracks: tracks}
	if len(tracks) > limit {
		response.Tracks = tracks[:limit]
		next := strconv.Itoa(offset + limit)
		response.NextCursor = &next
	}
	return response, nil
}

func (s *Store) Artists(ctx context.Context) ([]string, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT DISTINCT COALESCE(NULLIF(album_artist, ''), artist) AS name
		FROM tracks ORDER BY name`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	artists := make([]string, 0)
	for rows.Next() {
		var artist string
		if err := rows.Scan(&artist); err != nil {
			return nil, err
		}
		artists = append(artists, artist)
	}
	return artists, rows.Err()
}

func (s *Store) Albums(ctx context.Context) ([]model.AlbumResponse, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT COALESCE(NULLIF(album_artist, ''), artist) AS name,
		album, MIN(cover_id), COUNT(*) FROM tracks GROUP BY name, album ORDER BY name, album`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	albums := make([]model.AlbumResponse, 0)
	for rows.Next() {
		var album model.AlbumResponse
		if err := rows.Scan(&album.Artist, &album.Title, &album.CoverID, &album.TrackCount); err != nil {
			return nil, err
		}
		album.ID = AlbumID(album.Artist, album.Title)
		albums = append(albums, album)
	}
	return albums, rows.Err()
}

func (s *Store) AlbumByID(ctx context.Context, id string) (model.AlbumDetailResponse, error) {
	albums, err := s.Albums(ctx)
	if err != nil {
		return model.AlbumDetailResponse{}, err
	}
	for _, album := range albums {
		if album.ID != id {
			continue
		}
		rows, err := s.db.QueryContext(ctx, `SELECT `+trackColumns+` FROM tracks
			WHERE COALESCE(NULLIF(album_artist, ''), artist) = ? AND album = ?
			ORDER BY disc_number, track_number, path`, album.Artist, album.Title)
		if err != nil {
			return model.AlbumDetailResponse{}, err
		}
		tracks, err := scanTracks(rows)
		if err != nil {
			return model.AlbumDetailResponse{}, err
		}
		return model.AlbumDetailResponse{Album: album, Tracks: tracks}, nil
	}
	return model.AlbumDetailResponse{}, sql.ErrNoRows
}

func (s *Store) StorageStats(ctx context.Context) (model.StorageStats, error) {
	var stats model.StorageStats
	if err := s.db.QueryRowContext(ctx, `SELECT COUNT(*), COALESCE(SUM(size), 0),
		COALESCE(SUM(duration_ms), 0) FROM tracks`).Scan(
		&stats.TrackCount, &stats.TotalBytes, &stats.TotalDurationMS,
	); err != nil {
		return stats, err
	}
	artistRows, err := s.db.QueryContext(ctx, `SELECT COALESCE(NULLIF(album_artist, ''), artist) AS name,
		album, path, size FROM tracks ORDER BY name COLLATE NOCASE, path`)
	if err != nil {
		return stats, err
	}
	type artistAggregate struct {
		stats       model.ArtistStats
		albums      map[string]struct{}
		directories map[string]struct{}
	}
	aggregates := make(map[string]*artistAggregate)
	order := make([]string, 0)
	for artistRows.Next() {
		var name, album, trackPath string
		var size int64
		if err := artistRows.Scan(&name, &album, &trackPath, &size); err != nil {
			artistRows.Close()
			return stats, err
		}
		aggregate := aggregates[name]
		if aggregate == nil {
			aggregate = &artistAggregate{
				stats:       model.ArtistStats{Name: name, Directories: make([]string, 0)},
				albums:      make(map[string]struct{}),
				directories: make(map[string]struct{}),
			}
			aggregates[name] = aggregate
			order = append(order, name)
		}
		aggregate.stats.TrackCount++
		aggregate.stats.TotalBytes += size
		aggregate.albums[album] = struct{}{}
		directory := path.Dir(trackPath)
		if _, exists := aggregate.directories[directory]; !exists {
			aggregate.directories[directory] = struct{}{}
			aggregate.stats.Directories = append(aggregate.stats.Directories, directory)
		}
	}
	if err := artistRows.Close(); err != nil {
		return stats, err
	}
	if err := artistRows.Err(); err != nil {
		return stats, err
	}
	stats.Artists = make([]model.ArtistStats, 0, len(aggregates))
	for _, name := range order {
		aggregate := aggregates[name]
		aggregate.stats.AlbumCount = len(aggregate.albums)
		stats.Artists = append(stats.Artists, aggregate.stats)
	}
	stats.ArtistCount = len(stats.Artists)
	albums, err := s.Albums(ctx)
	if err != nil {
		return stats, err
	}
	stats.AlbumCount = len(albums)
	if err := s.db.QueryRowContext(ctx, `SELECT value FROM metadata WHERE key = 'generation'`).Scan(&stats.Generation); err != nil {
		return stats, err
	}
	rows, err := s.db.QueryContext(ctx, `SELECT format, COUNT(*), COALESCE(SUM(size), 0)
		FROM tracks GROUP BY format ORDER BY format`)
	if err != nil {
		return stats, err
	}
	defer rows.Close()
	stats.Formats = make([]model.FormatStats, 0)
	for rows.Next() {
		var format model.FormatStats
		if err := rows.Scan(&format.Format, &format.TrackCount, &format.TotalBytes); err != nil {
			return stats, err
		}
		stats.Formats = append(stats.Formats, format)
	}
	return stats, rows.Err()
}

func (s *Store) PublishTracks(ctx context.Context, tracks []model.Track) (int, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	var generation int
	if err := tx.QueryRowContext(ctx, `SELECT value FROM metadata WHERE key = 'generation'`).Scan(&generation); err != nil {
		return 0, err
	}
	if _, err := tx.ExecContext(ctx, `DELETE FROM tracks`); err != nil {
		return 0, err
	}
	stmt, err := tx.PrepareContext(ctx, `INSERT INTO tracks(`+trackColumns+`) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)`)
	if err != nil {
		return 0, err
	}
	defer stmt.Close()
	for _, track := range tracks {
		_, err := stmt.ExecContext(ctx, track.ID, track.Path, track.Size, track.ModifiedAt, track.SHA256,
			track.Title, track.Artist, track.Album, track.AlbumArtist, track.TrackNumber,
			track.DiscNumber, track.DurationMS, track.CoverID, track.Format)
		if err != nil {
			return 0, err
		}
	}
	generation++
	if _, err := tx.ExecContext(ctx, `UPDATE metadata SET value = ? WHERE key = 'generation'`, strconv.Itoa(generation)); err != nil {
		return 0, err
	}
	if err := tx.Commit(); err != nil {
		return 0, err
	}
	return generation, nil
}

func (s *Store) Manifest(ctx context.Context) (model.Manifest, error) {
	tracks, err := s.AllTracks(ctx)
	if err != nil {
		return model.Manifest{}, err
	}
	var generation int
	if err := s.db.QueryRowContext(ctx, `SELECT value FROM metadata WHERE key = 'generation'`).Scan(&generation); err != nil {
		return model.Manifest{}, err
	}
	payload, err := json.Marshal(tracks)
	if err != nil {
		return model.Manifest{}, err
	}
	hash := sha256.Sum256(payload)
	return model.Manifest{
		Generation: generation, CreatedAt: time.Now().UTC().Format(time.RFC3339),
		Tracks: tracks, ManifestSHA256: hex.EncodeToString(hash[:]),
	}, nil
}

func (s *Store) EnsureUser(ctx context.Context, username, passwordHash string) error {
	var count int
	if err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM users`).Scan(&count); err != nil {
		return err
	}
	if count > 0 {
		return nil
	}
	_, err := s.db.ExecContext(ctx, `INSERT INTO users(id, username, password_hash) VALUES(1, ?, ?)`, username, passwordHash)
	return err
}

func (s *Store) User(ctx context.Context) (string, string, error) {
	var username, hash string
	err := s.db.QueryRowContext(ctx, `SELECT username, password_hash FROM users WHERE id = 1`).Scan(&username, &hash)
	return username, hash, err
}

func TokenHash(token string) string {
	hash := sha256.Sum256([]byte(token))
	return hex.EncodeToString(hash[:])
}

func (s *Store) AddRefreshToken(ctx context.Context, hash string, expiresAt time.Time) error {
	_, err := s.db.ExecContext(ctx, `INSERT INTO refresh_tokens(token_hash, expires_at, created_at) VALUES(?,?,?)`,
		hash, expiresAt.Unix(), time.Now().Unix())
	return err
}

func (s *Store) RotateRefreshToken(ctx context.Context, oldHash, newHash string, expiresAt time.Time) (bool, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return false, err
	}
	defer tx.Rollback()
	result, err := tx.ExecContext(ctx, `DELETE FROM refresh_tokens WHERE token_hash = ? AND expires_at > ?`, oldHash, time.Now().Unix())
	if err != nil {
		return false, err
	}
	count, err := result.RowsAffected()
	if err != nil || count != 1 {
		return false, err
	}
	if _, err := tx.ExecContext(ctx, `INSERT INTO refresh_tokens(token_hash, expires_at, created_at) VALUES(?,?,?)`,
		newHash, expiresAt.Unix(), time.Now().Unix()); err != nil {
		return false, err
	}
	return true, tx.Commit()
}

func (s *Store) DeleteRefreshTokens(ctx context.Context) error {
	_, err := s.db.ExecContext(ctx, `DELETE FROM refresh_tokens`)
	return err
}

func AlbumID(artist, album string) string {
	hash := sha256.Sum256([]byte(strings.TrimSpace(artist) + "\x00" + strings.TrimSpace(album)))
	return hex.EncodeToString(hash[:16])
}
