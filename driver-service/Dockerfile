FROM golang:1.22-alpine AS build
WORKDIR /app
COPY go.mod go.sum ./
RUN go mod download
COPY cmd ./cmd
RUN CGO_ENABLED=0 go build -o /out/driver ./cmd/driver

# Distroless static: CA certificates, no shell and no Go toolchain.
FROM gcr.io/distroless/static-debian12:nonroot
COPY --from=build /out/driver /driver
USER nonroot:nonroot
EXPOSE 8083
ENTRYPOINT ["/driver"]
