FROM golang:1.27.5-bookworm AS build
WORKDIR /src
COPY server/go.mod server/go.sum ./
RUN go mod download
COPY server .
RUN CGO_ENABLED=0 go build -buildvcs=false -trimpath -ldflags='-s -w -X main.version=0.1.0' -o /baam ./cmd/baam
FROM debian:bookworm-slim
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates && rm -rf /var/lib/apt/lists/* && useradd --system --uid 10001 baam && mkdir /data && chown baam /data
COPY --from=build /baam /usr/local/bin/baam
USER 10001
ENV LISTEN=0.0.0.0:8080 STORAGE_DIR=/data
EXPOSE 8080
ENTRYPOINT ["/usr/local/bin/baam"]
CMD ["serve"]
