#!/usr/bin/env bash
set -euo pipefail
root_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if (( $# < 2 )); then
  echo "Usage: $0 REGISTRY_PREFIX TAG [MODULE ...]" >&2
  echo "Example: $0 ecommerce dev" >&2
  exit 2
fi
registry="$1"; tag="$2"; shift 2
[[ "$registry" =~ ^[a-z0-9][a-z0-9._:/-]*$ ]] || { echo 'Invalid registry prefix' >&2; exit 2; }
[[ "$tag" =~ ^[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}$ ]] || { echo 'Invalid image tag' >&2; exit 2; }
modules=("$@")
if (( ${#modules[@]} == 0 )); then
  modules=(config-server api-gateway customer product order payment notification migrations)
fi
for module in "${modules[@]}"; do
  case "$module" in
    customer|product|order|payment|notification|api-gateway|config-server|discovery)
      dockerfile="$root_dir/Dockerfile"
      build_args=(build --build-arg "MODULE=$module")
      [[ -z "${BASE_BUILD_IMAGE:-}" ]] || build_args+=(--build-arg "BASE_BUILD_IMAGE=$BASE_BUILD_IMAGE")
      [[ -z "${BASE_RUNTIME_IMAGE:-}" ]] || build_args+=(--build-arg "BASE_RUNTIME_IMAGE=$BASE_RUNTIME_IMAGE")
      ;;
    migrations)
      dockerfile="$root_dir/deploy/k8s/migrations/Dockerfile"
      build_args=(build)
      ;;
    *) echo "Unknown module: $module" >&2; exit 2 ;;
  esac
  [[ -f "$dockerfile" ]] || { echo "Missing Dockerfile for $module" >&2; exit 2; }
  # Keep the array nonempty: macOS Bash 3.2 treats empty arrays as unset under -u.
  [[ -z "${DOCKER_PLATFORM:-}" ]] || build_args+=(--platform "$DOCKER_PLATFORM")
  docker "${build_args[@]}" -f "$dockerfile" -t "$registry/$module:$tag" "$root_dir"
done
# Images are local only. Publishing and applying manifests are separate explicit actions.
