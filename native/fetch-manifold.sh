#!/bin/sh
# Fetches Manifold v4.0.0 (Apache-2.0) and refuses anything but the pinned commit.
set -eu
COMMIT=2800e3b453e4c16b4c28530d8cdaa6451d423369
TAG=v4.0.0
URL=https://github.com/elalish/manifold.git
cd "$(dirname "$0")"
DIR=third_party/manifold
MARK=$DIR/.pocketcad-commit

if [ -f "$MARK" ] && [ "$(cat "$MARK")" = "$COMMIT" ]; then exit 0; fi

rm -rf "$DIR"
mkdir -p third_party
git -c advice.detachedHead=false clone --quiet --depth 1 --branch "$TAG" "$URL" "$DIR"
GOT=$(git -C "$DIR" rev-parse HEAD)
if [ "$GOT" != "$COMMIT" ]; then
  echo "Manifold $TAG is $GOT, expected $COMMIT" >&2
  rm -rf "$DIR"
  exit 1
fi
printf '%s' "$COMMIT" > "$MARK"
