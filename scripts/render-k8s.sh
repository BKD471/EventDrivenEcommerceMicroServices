#!/usr/bin/env bash
set -euo pipefail
root_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$root_dir/scripts/helm-common.sh"
if (( $# != 4 )); then
  echo "Usage: $0 SERVICE|all dev|test|production REGISTRY_PREFIX TAG" >&2
  echo 'Renders independent releases offline. "all" concatenates their manifests; it is not an umbrella release.' >&2
  exit 2
fi
selected_service="$1"; environment="$2"; registry="$3"; tag="$4"
validate_helm_render_arguments "$environment" "$registry" "$tag"
if [[ "$selected_service" == all ]]; then
  selected_services=("${HELM_SERVICES[@]}")
else
  helm_chart_path "$selected_service" >/dev/null
  selected_services=("$selected_service")
fi
for service_name in "${selected_services[@]}"; do
  chart_dir="$(helm_chart_path "$service_name")"
  "${HELM:-helm}" template "$service_name" "$chart_dir" --namespace "ecommerce-$environment" \
    --values "$chart_dir/environments/$environment/values.yaml" \
    --set-string "image.registry=$registry" --set-string "image.tag=$tag"
done
