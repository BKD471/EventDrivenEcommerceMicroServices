#!/usr/bin/env bash
set -euo pipefail
root_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if (( $# != 3 )); then
  echo "Usage: $0 dev|production REGISTRY_PREFIX TAG" >&2
  echo "Writes application manifests to stdout; does not contact a cluster." >&2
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
render_dir="$(mktemp -d "$root_dir/deploy/k8s/overlays/.render.XXXXXX")"
trap 'rm -rf "$render_dir"' EXIT
{
  printf 'apiVersion: kustomize.config.k8s.io/v1beta1\nkind: Kustomization\nresources:\n  - ../%s\nimages:\n' "$environment"
  for module in customer product order payment notification api-gateway config-server; do
    printf '  - name: ecommerce/%s\n    newName: %s/%s\n    newTag: %s\n' "$module" "$registry" "$module" "$tag"
  done
} > "$render_dir/kustomization.yaml"
kubectl kustomize "$render_dir"
