# syntax=docker/dockerfile:1@sha256:4edf897a3ffa55b89f906fc8cc78afdb3f1834cc9c7083565e611a8a7d5fe99e

# Local `docker build .` builds the frontend and server binary from source and
# produces the `local` image. CI builds the binary on the runner (reusing its
# Go and npm caches) and targets `ci` with the prebuilt `vikunja` binary in the
# build context; BuildKit skips the source-building stages for that target.

FROM --platform=$BUILDPLATFORM node:24.21.0-alpine@sha256:ebfe2f90462722a7a4de65e91990e97fe0d401c70e0e762c5b53302f905ec1c1 AS frontendbuilder

WORKDIR /build

COPY web/package.json web/package-lock.json ./
RUN npm ci
COPY web/ ./
ARG RELEASE_VERSION
RUN APP_VERSION="$RELEASE_VERSION" APP_COMMIT="$RELEASE_VERSION" npm run build

FROM --platform=$BUILDPLATFORM golang:1.27-bookworm@sha256:d545147393d9f53226bb60624f0f53a6173493c9d3eb456ec800e15b9152036e AS apibuilder

WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . ./
COPY --from=frontendbuilder /build/dist ./web/dist

ARG RELEASE_VERSION
RUN CGO_ENABLED=1 go build -buildvcs=false \
        -tags "osusergo netgo" \
        -ldflags "-s -w -linkmode external -extldflags '-static' -X code.vikunja.io/api/pkg/version.Version=${RELEASE_VERSION} -X 'main.Tags=osusergo netgo'" \
        -o /build/vikunja .

# Minimal runtime files: CA certificates and a world-writable /tmp. Alpine ships
# both out of the box, so no package installation is needed.
FROM alpine:3.22@sha256:49340b346798875b5592e5d420241f2f9cfba5f47e62ebb1446a1b34734e898f AS rootfs

#  ┬─┐┬ ┐┌┐┐┌┐┐┬─┐┬─┐
#  │┬┘│ │││││││├─ │┬┘
#  ┘└┘┘─┘┘└┘┘└┘┴─┘┘└┘

# The actual image
FROM scratch AS base

ARG RELEASE_VERSION

# GHCR links the package to the repository named in image.source.
LABEL org.opencontainers.image.url='https://github.com/minustimesplus/opentick'
LABEL org.opencontainers.image.source='https://github.com/minustimesplus/opentick'
LABEL org.opencontainers.image.licenses='AGPLv3'
LABEL org.opencontainers.image.title='OpenTick'
LABEL org.opencontainers.image.version=$RELEASE_VERSION

WORKDIR /app/vikunja
ENTRYPOINT [ "/app/vikunja/vikunja" ]
# Running the entrypoint path as a command also works when an image has no CMD.
CMD [ "web" ]
EXPOSE 3456

COPY --from=rootfs /etc/ssl/certs/ca-certificates.crt /etc/ssl/certs/
COPY --from=rootfs --chown=1000:1000 --chmod=1777 /tmp /tmp

USER 1000

ENV VIKUNJA_SERVICE_ROOTPATH=/app/vikunja/
ENV VIKUNJA_DATABASE_PATH=/db/vikunja.db

FROM base AS ci
COPY --chown=1000:1000 --chmod=755 vikunja /app/vikunja/vikunja

FROM base AS local
COPY --from=apibuilder --chown=1000:1000 --chmod=755 /build/vikunja /app/vikunja/vikunja
