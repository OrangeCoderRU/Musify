package auth

import (
	"context"
	"crypto/rand"
	"encoding/base64"
	"errors"
	"time"

	"github.com/golang-jwt/jwt/v5"
	"golang.org/x/crypto/bcrypt"

	"musify/internal/model"
	"musify/internal/store"
)

const (
	accessTTL  = 20 * time.Minute
	refreshTTL = 30 * 24 * time.Hour
)

var ErrInvalidCredentials = errors.New("invalid credentials")

type Service struct {
	store     *store.Store
	jwtSecret []byte
}

func NewService(ctx context.Context, store *store.Store, secret, username, password string) (*Service, error) {
	hash, err := bcrypt.GenerateFromPassword([]byte(password), bcrypt.DefaultCost)
	if err != nil {
		return nil, err
	}
	if err := store.EnsureUser(ctx, username, string(hash)); err != nil {
		return nil, err
	}
	return &Service{store: store, jwtSecret: []byte(secret)}, nil
}

func (s *Service) Login(ctx context.Context, username, password string) (model.LoginResponse, error) {
	storedUser, hash, err := s.store.User(ctx)
	if err != nil || storedUser != username || bcrypt.CompareHashAndPassword([]byte(hash), []byte(password)) != nil {
		return model.LoginResponse{}, ErrInvalidCredentials
	}
	return s.issueTokens(ctx, "")
}

func (s *Service) Refresh(ctx context.Context, refreshToken string) (model.LoginResponse, error) {
	if refreshToken == "" {
		return model.LoginResponse{}, ErrInvalidCredentials
	}
	return s.issueTokens(ctx, refreshToken)
}

func (s *Service) issueTokens(ctx context.Context, oldRefresh string) (model.LoginResponse, error) {
	refreshToken, err := randomToken()
	if err != nil {
		return model.LoginResponse{}, err
	}
	newHash := store.TokenHash(refreshToken)
	expires := time.Now().Add(refreshTTL)
	if oldRefresh == "" {
		if err := s.store.AddRefreshToken(ctx, newHash, expires); err != nil {
			return model.LoginResponse{}, err
		}
	} else {
		valid, err := s.store.RotateRefreshToken(ctx, store.TokenHash(oldRefresh), newHash, expires)
		if err != nil {
			return model.LoginResponse{}, err
		}
		if !valid {
			return model.LoginResponse{}, ErrInvalidCredentials
		}
	}
	accessToken, err := s.accessToken()
	if err != nil {
		return model.LoginResponse{}, err
	}
	return model.LoginResponse{
		AccessToken: accessToken, RefreshToken: refreshToken, ExpiresIn: int64(accessTTL.Seconds()),
	}, nil
}

func (s *Service) accessToken() (string, error) {
	now := time.Now()
	claims := jwt.RegisteredClaims{
		Subject:   "musify-user",
		IssuedAt:  jwt.NewNumericDate(now),
		NotBefore: jwt.NewNumericDate(now.Add(-5 * time.Second)),
		ExpiresAt: jwt.NewNumericDate(now.Add(accessTTL)),
	}
	return jwt.NewWithClaims(jwt.SigningMethodHS256, claims).SignedString(s.jwtSecret)
}

func (s *Service) ValidateAccess(token string) error {
	claims := &jwt.RegisteredClaims{}
	parsed, err := jwt.ParseWithClaims(token, claims, func(token *jwt.Token) (any, error) {
		return s.jwtSecret, nil
	}, jwt.WithValidMethods([]string{jwt.SigningMethodHS256.Alg()}))
	if err != nil || !parsed.Valid {
		return ErrInvalidCredentials
	}
	return nil
}

func (s *Service) Logout(ctx context.Context) error {
	return s.store.DeleteRefreshTokens(ctx)
}

func randomToken() (string, error) {
	bytes := make([]byte, 32)
	if _, err := rand.Read(bytes); err != nil {
		return "", err
	}
	return base64.RawURLEncoding.EncodeToString(bytes), nil
}
