#!/bin/bash
set -euo pipefail
if [[ -n "${MUSICBRAINZ_CRAWL_ARCHIVE:-}" ]]; then
    echo 'Staging immutable crawl archive onto the Linux filesystem before Spark execution.'
    mkdir -p /tmp/musicbrainz-crawl
    tar -xf "$MUSICBRAINZ_CRAWL_ARCHIVE" -C /tmp/musicbrainz-crawl
fi
exec /opt/spark/bin/spark-submit "$@"
