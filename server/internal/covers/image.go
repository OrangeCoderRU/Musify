package covers

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"hash/fnv"
	"image"
	"image/color"
	"image/jpeg"
	_ "image/png"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"

	xdraw "golang.org/x/image/draw"
	"golang.org/x/image/font"
	"golang.org/x/image/font/gofont/goregular"
	"golang.org/x/image/font/opentype"
	"golang.org/x/image/math/fixed"
	_ "golang.org/x/image/webp"

	"musify/internal/store"
)

const (
	maxDimension = 1200
	maxPixels    = 40_000_000
)

type ImageStore struct {
	directory string
	database  *store.Store
}

func NewImageStore(dataDir string, database *store.Store) *ImageStore {
	return &ImageStore{directory: filepath.Join(dataDir, "covers"), database: database}
}

func (s *ImageStore) Save(ctx context.Context, data []byte, source, sourceURL string) (string, error) {
	config, format, err := image.DecodeConfig(bytes.NewReader(data))
	if err != nil {
		return "", fmt.Errorf("decode cover config: %w", err)
	}
	if format != "jpeg" && format != "png" && format != "webp" {
		return "", fmt.Errorf("unsupported cover format %q", format)
	}
	if config.Width < 64 || config.Height < 64 || config.Width*config.Height > maxPixels {
		return "", fmt.Errorf("invalid cover dimensions %dx%d", config.Width, config.Height)
	}
	decoded, _, err := image.Decode(bytes.NewReader(data))
	if err != nil {
		return "", fmt.Errorf("decode cover: %w", err)
	}
	decoded = resize(decoded, maxDimension)
	var encoded bytes.Buffer
	if err := jpeg.Encode(&encoded, decoded, &jpeg.Options{Quality: 90}); err != nil {
		return "", err
	}
	bounds := decoded.Bounds()
	return s.write(ctx, encoded.Bytes(), "image/jpeg", bounds.Dx(), bounds.Dy(), source, sourceURL)
}

func (s *ImageStore) Generate(ctx context.Context, artist, album string) (string, error) {
	const size = 600
	hash := fnv.New32a()
	_, _ = io.WriteString(hash, artist+"\x00"+album)
	base := hash.Sum32()
	background := color.RGBA{R: 45 + uint8(base&0x3f), G: 55 + uint8((base>>8)&0x3f), B: 65 + uint8((base>>16)&0x3f), A: 255}
	canvas := image.NewRGBA(image.Rect(0, 0, size, size))
	xdraw.Draw(canvas, canvas.Bounds(), image.NewUniform(background), image.Point{}, xdraw.Src)
	accent := color.RGBA{R: 100 + uint8(base&0x7f), G: 100 + uint8((base>>8)&0x7f), B: 100 + uint8((base>>16)&0x7f), A: 255}
	xdraw.Draw(canvas, image.Rect(0, 0, 18, size), image.NewUniform(accent), image.Point{}, xdraw.Src)

	parsed, err := opentype.Parse(goregular.TTF)
	if err != nil {
		return "", err
	}
	face, err := opentype.NewFace(parsed, &opentype.FaceOptions{Size: 30, DPI: 72, Hinting: font.HintingFull})
	if err != nil {
		return "", err
	}
	defer face.Close()
	small, err := opentype.NewFace(parsed, &opentype.FaceOptions{Size: 21, DPI: 72, Hinting: font.HintingFull})
	if err != nil {
		return "", err
	}
	defer small.Close()
	drawWrapped(canvas, face, firstNonEmpty(album, "Unknown album"), 50, 190, 42, color.White)
	drawWrapped(canvas, small, firstNonEmpty(artist, "Unknown artist"), 50, 350, 30, color.RGBA{225, 230, 228, 255})
	var encoded bytes.Buffer
	if err := jpeg.Encode(&encoded, canvas, &jpeg.Options{Quality: 90}); err != nil {
		return "", err
	}
	return s.write(ctx, encoded.Bytes(), "image/jpeg", size, size, "generated", "")
}

func (s *ImageStore) RecordExisting(ctx context.Context, id, source string) error {
	path := filepath.Join(s.directory, id)
	file, err := os.Open(path)
	if err != nil {
		return err
	}
	config, _, err := image.DecodeConfig(file)
	if err != nil {
		file.Close()
		return err
	}
	if _, err := file.Seek(0, io.SeekStart); err != nil {
		file.Close()
		return err
	}
	header := make([]byte, 512)
	count, _ := io.ReadFull(file, header)
	file.Close()
	mime := http.DetectContentType(header[:count])
	info, err := os.Stat(path)
	if err != nil {
		return err
	}
	return s.database.RecordCover(ctx, id, mime, config.Width, config.Height, info.Size(), source, "")
}

func (s *ImageStore) write(ctx context.Context, data []byte, mime string, width, height int, source, sourceURL string) (string, error) {
	if err := ctx.Err(); err != nil {
		return "", err
	}
	hash := sha256.Sum256(data)
	id := hex.EncodeToString(hash[:])
	if err := os.MkdirAll(s.directory, 0700); err != nil {
		return "", err
	}
	target := filepath.Join(s.directory, id)
	if _, err := os.Stat(target); os.IsNotExist(err) {
		temporary, err := os.CreateTemp(s.directory, "cover-*.partial")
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
		if err := os.Rename(name, target); err != nil {
			if _, statErr := os.Stat(target); statErr != nil {
				return "", err
			}
		}
	}
	if err := s.database.RecordCover(ctx, id, mime, width, height, int64(len(data)), source, sourceURL); err != nil {
		return "", err
	}
	return id, nil
}

func resize(source image.Image, limit int) image.Image {
	bounds := source.Bounds()
	width, height := bounds.Dx(), bounds.Dy()
	if width <= limit && height <= limit {
		return source
	}
	ratio := float64(limit) / float64(width)
	if height > width {
		ratio = float64(limit) / float64(height)
	}
	target := image.NewRGBA(image.Rect(0, 0, int(float64(width)*ratio), int(float64(height)*ratio)))
	xdraw.CatmullRom.Scale(target, target.Bounds(), source, bounds, xdraw.Over, nil)
	return target
}

func drawWrapped(destination *image.RGBA, face font.Face, value string, x, y, lineHeight int, ink color.Color) {
	drawer := font.Drawer{Dst: destination, Src: image.NewUniform(ink), Face: face}
	words := strings.Fields(value)
	line := ""
	for _, word := range words {
		candidate := strings.TrimSpace(line + " " + word)
		if line != "" && drawer.MeasureString(candidate) > 500 {
			drawer.Dot = fixedPoint(x, y)
			drawer.DrawString(line)
			y += lineHeight
			line = word
		} else {
			line = candidate
		}
	}
	if line != "" {
		drawer.Dot = fixedPoint(x, y)
		drawer.DrawString(line)
	}
}

func fixedPoint(x, y int) fixed.Point26_6 {
	return fixed.P(x, y)
}

func firstNonEmpty(values ...string) string {
	for _, value := range values {
		if strings.TrimSpace(value) != "" {
			return value
		}
	}
	return ""
}
