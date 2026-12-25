package store

import (
	"context"
	"database/sql"
	"time"

	"musify/internal/model"
)

const resolutionColumns = `album_key, artist, album, title, query_hash, status, cover_id,
	provider, external_id, source_url, confidence, attempts, next_retry_at, last_error`

func scanResolution(row rowScanner) (model.CoverResolution, error) {
	var resolution model.CoverResolution
	var nextRetry sql.NullInt64
	err := row.Scan(&resolution.AlbumKey, &resolution.Artist, &resolution.Album, &resolution.Title,
		&resolution.QueryHash, &resolution.Status, &resolution.CoverID, &resolution.Provider,
		&resolution.ExternalID, &resolution.SourceURL, &resolution.Confidence, &resolution.Attempts,
		&nextRetry, &resolution.LastError)
	if nextRetry.Valid {
		value := time.Unix(nextRetry.Int64, 0).UTC()
		resolution.NextRetry = &value
	}
	return resolution, err
}

func (s *Store) CoverResolution(ctx context.Context, albumKey string) (model.CoverResolution, error) {
	row := s.db.QueryRowContext(ctx, `SELECT `+resolutionColumns+` FROM album_cover_resolution WHERE album_key = ?`, albumKey)
	return scanResolution(row)
}

func (s *Store) SaveCoverResolution(ctx context.Context, resolution model.CoverResolution) error {
	_, err := s.db.ExecContext(ctx, `INSERT INTO album_cover_resolution(
		album_key, artist, album, title, query_hash, status, cover_id, provider, external_id,
		source_url, confidence, attempts, next_retry_at, last_error, updated_at
	) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(album_key) DO UPDATE SET
		artist=excluded.artist, album=excluded.album, title=excluded.title, query_hash=excluded.query_hash,
		status=excluded.status, cover_id=excluded.cover_id, provider=excluded.provider,
		external_id=excluded.external_id, source_url=excluded.source_url, confidence=excluded.confidence,
		attempts=excluded.attempts, next_retry_at=excluded.next_retry_at, last_error=excluded.last_error,
		updated_at=excluded.updated_at`,
		resolution.AlbumKey, resolution.Artist, resolution.Album, resolution.Title, resolution.QueryHash,
		resolution.Status, resolution.CoverID, resolution.Provider, resolution.ExternalID, resolution.SourceURL,
		resolution.Confidence, resolution.Attempts, nullableUnix(resolution.NextRetry), resolution.LastError,
		time.Now().Unix())
	return err
}

func nullableUnix(value *time.Time) any {
	if value == nil {
		return nil
	}
	return value.Unix()
}

func (s *Store) RecordCover(ctx context.Context, id, mimeType string, width, height int, size int64, source, sourceURL string) error {
	_, err := s.db.ExecContext(ctx, `INSERT INTO covers(id, mime_type, width, height, byte_size, source, source_url, created_at)
		VALUES(?,?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET mime_type=excluded.mime_type,
		width=excluded.width, height=excluded.height, byte_size=excluded.byte_size,
		source=excluded.source, source_url=excluded.source_url`,
		id, mimeType, width, height, size, source, sourceURL, time.Now().Unix())
	return err
}

func (s *Store) ClaimCoverResolution(ctx context.Context, now time.Time) (model.CoverResolution, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return model.CoverResolution{}, err
	}
	defer tx.Rollback()
	row := tx.QueryRowContext(ctx, `SELECT `+resolutionColumns+` FROM album_cover_resolution
		WHERE status IN ('pending', 'retry', 'not_found', 'review')
		AND (next_retry_at IS NULL OR next_retry_at <= ?) ORDER BY updated_at LIMIT 1`, now.Unix())
	resolution, err := scanResolution(row)
	if err != nil {
		return model.CoverResolution{}, err
	}
	if _, err = tx.ExecContext(ctx, `UPDATE album_cover_resolution SET status='processing', attempts=attempts+1,
		updated_at=? WHERE album_key=?`, now.Unix(), resolution.AlbumKey); err != nil {
		return model.CoverResolution{}, err
	}
	resolution.Status = "processing"
	resolution.Attempts++
	return resolution, tx.Commit()
}

func (s *Store) ResetProcessingCovers(ctx context.Context) error {
	_, err := s.db.ExecContext(ctx, `UPDATE album_cover_resolution SET status='pending', next_retry_at=NULL WHERE status='processing'`)
	return err
}

func (s *Store) ApplyCoverResolution(ctx context.Context, resolution model.CoverResolution) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	result, err := tx.ExecContext(ctx, `UPDATE tracks SET cover_id=? WHERE album=? AND
		COALESCE(NULLIF(album_artist, ''), artist)=? AND (cover_id IS NOT ? OR cover_id IS NULL)`,
		resolution.CoverID, resolution.Album, resolution.Artist, resolution.CoverID)
	if err != nil {
		return err
	}
	changed, err := result.RowsAffected()
	if err != nil {
		return err
	}
	if _, err = tx.ExecContext(ctx, `UPDATE album_cover_resolution SET artist=?, album=?, title=?, query_hash=?,
		status=?, cover_id=?, provider=?, external_id=?, source_url=?, confidence=?, next_retry_at=?,
		last_error=?, updated_at=? WHERE album_key=?`, resolution.Artist, resolution.Album, resolution.Title,
		resolution.QueryHash, resolution.Status, resolution.CoverID, resolution.Provider, resolution.ExternalID,
		resolution.SourceURL, resolution.Confidence, nullableUnix(resolution.NextRetry), resolution.LastError,
		time.Now().Unix(), resolution.AlbumKey); err != nil {
		return err
	}
	if resolution.Status == "found" || resolution.Status == "manual" {
		if _, err = tx.ExecContext(ctx, `DELETE FROM cover_candidates WHERE album_key=?`, resolution.AlbumKey); err != nil {
			return err
		}
	}
	if changed > 0 {
		if _, err = tx.ExecContext(ctx, `UPDATE metadata SET value=CAST(value AS INTEGER)+1 WHERE key='generation'`); err != nil {
			return err
		}
	}
	return tx.Commit()
}

func (s *Store) PruneCoverResolutions(ctx context.Context, validKeys map[string]struct{}) error {
	rows, err := s.db.QueryContext(ctx, `SELECT album_key FROM album_cover_resolution`)
	if err != nil {
		return err
	}
	var obsolete []string
	for rows.Next() {
		var key string
		if err := rows.Scan(&key); err != nil {
			rows.Close()
			return err
		}
		if _, exists := validKeys[key]; !exists {
			obsolete = append(obsolete, key)
		}
	}
	if err := rows.Close(); err != nil {
		return err
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	for _, key := range obsolete {
		if _, err := tx.ExecContext(ctx, `DELETE FROM album_cover_resolution WHERE album_key=?`, key); err != nil {
			return err
		}
	}
	return tx.Commit()
}

func (s *Store) RequeueEmptyCoverReviews(ctx context.Context) error {
	_, err := s.db.ExecContext(ctx, `UPDATE album_cover_resolution SET status='pending', next_retry_at=NULL, updated_at=?
		WHERE status='review' AND NOT EXISTS (SELECT 1 FROM cover_candidates WHERE album_key=album_cover_resolution.album_key)`, time.Now().Unix())
	return err
}

func (s *Store) RetryFailedCovers(ctx context.Context) error {
	_, err := s.db.ExecContext(ctx, `UPDATE album_cover_resolution SET status='pending', next_retry_at=NULL,
		last_error='', updated_at=? WHERE status IN ('retry', 'not_found', 'review')`, time.Now().Unix())
	return err
}

func (s *Store) CoverStats(ctx context.Context) (model.CoverStats, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT status, provider, COUNT(*) FROM album_cover_resolution GROUP BY status, provider`)
	if err != nil {
		return model.CoverStats{}, err
	}
	defer rows.Close()
	var stats model.CoverStats
	for rows.Next() {
		var status, provider string
		var count int
		if err := rows.Scan(&status, &provider, &count); err != nil {
			return stats, err
		}
		stats.Total += count
		switch status {
		case "pending", "processing", "retry":
			stats.Pending += count
		case "review":
			stats.Review += count
		case "not_found":
			stats.Failed += count
		}
		switch provider {
		case "embedded", "local":
			stats.Embedded += count
		case "generated":
			stats.Generated += count
		case "":
		default:
			stats.External += count
		}
	}
	return stats, rows.Err()
}

func (s *Store) ReplaceCoverCandidates(ctx context.Context, albumKey string, candidates []model.CoverCandidate) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err := tx.ExecContext(ctx, `DELETE FROM cover_candidates WHERE album_key=?`, albumKey); err != nil {
		return err
	}
	for position, candidate := range candidates {
		if _, err := tx.ExecContext(ctx, `INSERT INTO cover_candidates(
			album_key, artist, album, title, image_url, source_url, external_id, provider, confidence, position
		) VALUES(?,?,?,?,?,?,?,?,?,?)`, albumKey, candidate.Artist, candidate.Album, candidate.Title,
			candidate.ImageURL, candidate.SourceURL, candidate.ExternalID, candidate.Provider,
			candidate.Confidence, position); err != nil {
			return err
		}
	}
	return tx.Commit()
}

func (s *Store) CoverReviews(ctx context.Context) ([]model.CoverReview, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT album_key, artist, album, title, cover_id
		FROM album_cover_resolution WHERE status='review' ORDER BY artist, album`)
	if err != nil {
		return nil, err
	}
	reviews := make([]model.CoverReview, 0)
	for rows.Next() {
		var review model.CoverReview
		if err := rows.Scan(&review.AlbumKey, &review.Artist, &review.Album, &review.Title, &review.CoverID); err != nil {
			rows.Close()
			return nil, err
		}
		reviews = append(reviews, review)
	}
	if err := rows.Close(); err != nil {
		return nil, err
	}
	for index := range reviews {
		candidateRows, err := s.db.QueryContext(ctx, `SELECT id, album_key, artist, album, title, image_url,
			source_url, external_id, provider, confidence FROM cover_candidates WHERE album_key=? ORDER BY position`, reviews[index].AlbumKey)
		if err != nil {
			return nil, err
		}
		candidates := make([]model.CoverCandidate, 0)
		for candidateRows.Next() {
			candidate, err := scanCoverCandidate(candidateRows)
			if err != nil {
				candidateRows.Close()
				return nil, err
			}
			candidates = append(candidates, candidate)
		}
		if err := candidateRows.Close(); err != nil {
			return nil, err
		}
		reviews[index].Candidates = candidates
	}
	return reviews, nil
}

func (s *Store) CoverCandidate(ctx context.Context, id int64) (model.CoverCandidate, error) {
	row := s.db.QueryRowContext(ctx, `SELECT id, album_key, artist, album, title, image_url,
		source_url, external_id, provider, confidence FROM cover_candidates WHERE id=?`, id)
	return scanCoverCandidate(row)
}

func scanCoverCandidate(row rowScanner) (model.CoverCandidate, error) {
	var candidate model.CoverCandidate
	err := row.Scan(&candidate.ID, &candidate.AlbumKey, &candidate.Artist, &candidate.Album, &candidate.Title,
		&candidate.ImageURL, &candidate.SourceURL, &candidate.ExternalID, &candidate.Provider, &candidate.Confidence)
	return candidate, err
}
