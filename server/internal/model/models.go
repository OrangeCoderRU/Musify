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
	Name        string   `json:"name"`
	TrackCount  int      `json:"trackCount"`
	AlbumCount  int      `json:"albumCount"`
	TotalBytes  int64    `json:"totalBytes"`
	Directories []string `json:"directories"`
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

type CoverResolution struct {
	AlbumKey   string     `json:"albumKey"`
	Artist     string     `json:"artist"`
	Album      string     `json:"album"`
	Title      string     `json:"title"`
	QueryHash  string     `json:"queryHash"`
	Status     string     `json:"status"`
	CoverID    *string    `json:"coverId"`
	Provider   string     `json:"provider,omitempty"`
	ExternalID string     `json:"externalId,omitempty"`
	SourceURL  string     `json:"sourceUrl,omitempty"`
	Confidence int        `json:"confidence"`
	Attempts   int        `json:"attempts"`
	NextRetry  *time.Time `json:"nextRetryAt,omitempty"`
	LastError  string     `json:"lastError,omitempty"`
}

type CoverStats struct {
	Total     int    `json:"coversTotal"`
	Embedded  int    `json:"embedded"`
	External  int    `json:"external"`
	Generated int    `json:"generated"`
	Pending   int    `json:"pending"`
	Review    int    `json:"review"`
	Failed    int    `json:"failed"`
	Current   string `json:"currentAlbum,omitempty"`
}

type CoverCandidate struct {
	ID         int64  `json:"id"`
	AlbumKey   string `json:"-"`
	Artist     string `json:"artist"`
	Album      string `json:"album"`
	Title      string `json:"title"`
	ImageURL   string `json:"-"`
	SourceURL  string `json:"sourceUrl"`
	ExternalID string `json:"externalId"`
	Provider   string `json:"provider"`
	Confidence int    `json:"confidence"`
}

type CoverReview struct {
	AlbumKey   string           `json:"albumKey"`
	Artist     string           `json:"artist"`
	Album      string           `json:"album"`
	Title      string           `json:"title"`
	CoverID    *string          `json:"coverId"`
	Candidates []CoverCandidate `json:"candidates"`
}
