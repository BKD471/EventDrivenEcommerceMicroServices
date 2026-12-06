#!/usr/bin/env bash
set -euo pipefail
root_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$root_dir/scripts/helm-common.sh"
if (( $# != 4 )); then
  echo "Usage: $0 product-service|order-service|payment-service dev|test|production REGISTRY_PREFIX TAG" >&2
  echo 'Renders the migration hook owned by that service. Install or upgrade the service chart to run it.' >&2
  exit 2
fi
service_name="$1"; environment="$2"; registry="$3"; tag="$4"
case "$service_name" in
  product-service|order-service|payment-service) ;;
  *) echo 'Only product-service, order-service and payment-service own SQL migrations.' >&2; exit 2 ;;
esac
validate_helm_render_arguments "$environment" "$registry" "$tag"
chart_dir="$(helm_chart_path "$service_name")"
exec "${HELM:-helm}" template "$service_name" "$chart_dir" --namespace "ecommerce-$environment" \
  --values "$chart_dir/environments/$environment/values.yaml" \
  --set-string "image.registry=$registry" --set-string "image.tag=$tag" \
  --show-only templates/migration.yaml
