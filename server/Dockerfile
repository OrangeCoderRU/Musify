FROM golang:1.26-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . .
RUN CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags="-s -w" -o /out/musify-server ./cmd/musify-server

FROM alpine:3.23
RUN apk add --no-cache ffmpeg && addgroup -S musify && adduser -S -G musify musify
COPY --from=build /out/musify-server /usr/local/bin/musify-server
USER musify
EXPOSE 8080
VOLUME ["/data"]
HEALTHCHECK --interval=30s --timeout=5s --retries=3 CMD wget -q -O /dev/null http://127.0.0.1:8080/health || exit 1
ENTRYPOINT ["/usr/local/bin/musify-server"]
