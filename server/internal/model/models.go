package model

import "time"

type Track struct {
	ID          string  `json:"id"`
	Path        string  `json:"path"`
	Size        int64   `json:"size"`
	ModifiedAt  string  `json:"modifiedAt"`
	SHA256      string  `json:"sha256"`
	Title       string  `json:"title"`
	Artist      string  `json:"artist"`
	Album       string  `json:"album"`
	AlbumArtist *string `json:"albumArtist"`
	TrackNumber int     `json:"trackNumber"`
	DiscNumber  int     `json:"discNumber"`
	DurationMS  int64   `json:"durationMs"`
	CoverID     *string `json:"coverId"`
	Format      string  `json:"format"`
}

type Manifest struct {
	Generation     int     `json:"generation"`
	CreatedAt      string  `json:"createdAt"`
	Tracks         []Track `json:"tracks"`
	ManifestSHA256 string  `json:"manifestSha256"`
}

type LoginRequest struct {
	Username string `json:"username"`
	Password string `json:"password"`
}

type RefreshRequest struct {
	RefreshToken string `json:"refreshToken"`
}

type LoginResponse struct {
	AccessToken  string `json:"accessToken"`
	RefreshToken string `json:"refreshToken"`
	ExpiresIn    int64  `json:"expiresIn"`
}

type AlbumResponse struct {
	ID         string  `json:"id"`
	Title      string  `json:"title"`
	Artist     string  `json:"artist"`
	Year       *int    `json:"year"`
	CoverID    *string `json:"coverId"`
	TrackCount int     `json:"trackCount"`
}

type TracksResponse struct {
	Tracks     []Track `json:"tracks"`
	NextCursor *string `json:"nextCursor"`
}

type AlbumDetailResponse struct {
	Album  AlbumResponse `json:"album"`
	Tracks []Track       `json:"tracks"`
}

type FormatStats struct {
	Format     string `json:"format"`
	TrackCount int    `json:"trackCount"`
	TotalBytes int64  `json:"totalBytes"`
}

type ArtistStats struct {
	Name       string `json:"name"`
	TrackCount int    `json:"trackCount"`
	AlbumCount int    `json:"albumCount"`
	TotalBytes int64  `json:"totalBytes"`
}

type StorageStats struct {
	Directory       string        `json:"directory"`
	Generation      int           `json:"generation"`
	TrackCount      int           `json:"trackCount"`
	ArtistCount     int           `json:"artistCount"`
	AlbumCount      int           `json:"albumCount"`
	TotalBytes      int64         `json:"totalBytes"`
	TotalDurationMS int64         `json:"totalDurationMs"`
	Artists         []ArtistStats `json:"artists"`
	Formats         []FormatStats `json:"formats"`
}

type ScanStatus struct {
	Running         bool       `json:"running"`
	StartedAt       *time.Time `json:"startedAt"`
	FinishedAt      *time.Time `json:"finishedAt"`
	DurationMS      int64      `json:"durationMs"`
	ProcessedTracks int        `json:"processedTracks"`
	ExistingTracks  int        `json:"existingTracks"`
	LastGeneration  int        `json:"lastGeneration"`
	Error           string     `json:"error,omitempty"`
}
