#!/bin/sh
# Regenerates the live demo of the docs site from the bookshop model in docs/demo/: it puts both models in canonical form
# and writes docs/public/demo/bookshop.html, the viewer page that the site embeds, with the Change tab from base to head.
# Run it from anywhere, with the wiremap on the PATH built from this checkout, after changing the model or the viewer.
#
#   scripts/docs-demo.sh
set -eu

cd "$(dirname "$0")/.."
wiremap fmt --root docs/demo/base
wiremap fmt --root docs/demo/head
mkdir -p docs/public/demo
wiremap view --base docs/demo/base --root docs/demo/head --out docs/public/demo/bookshop.html --no-open
