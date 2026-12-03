#!/usr/bin/env bash
set -euo pipefail
root_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if (( $# != 3 )); then
  echo "Usage: $0 dev|production REGISTRY_PREFIX TAG" >&2
  echo "Writes database migration manifests to stdout; does not contact a cluster." >&2
  exit 2
fi
environment="$1"; registry="$2"; tag="$3"
case "$environment" in dev|production) ;; *) echo 'Unknown environment' >&2; exit 2 ;; esac
[[ "$registry" =~ ^[a-z0-9][a-z0-9._:/-]*$ ]] || { echo 'Invalid registry prefix' >&2; exit 2; }
[[ "$tag" =~ ^[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}$ ]] || { echo 'Invalid image tag' >&2; exit 2; }
if [[ "$environment" == production && "$tag" =~ ^(latest|dev|release-required)$ ]]; then
  echo 'Production requires a unique release tag, such as a Git commit SHA.' >&2
  exit 2
fi
chart_dir="$root_dir/deploy/helm/ecommerce-migrations"
values_file="$chart_dir/values.yaml"
[[ "$environment" != production ]] || values_file="$chart_dir/values-production.yaml"
exec helm template ecommerce-migrations "$chart_dir" --namespace "ecommerce-$environment" \
  --values "$values_file" --set-string "image.registry=$registry" --set-string "image.tag=$tag"
