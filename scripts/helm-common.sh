#!/usr/bin/env bash
# Shared by the offline render scripts; does not modify charts or dependencies.
HELM_SERVICES=(config-server api-gateway customer-service product-service order-service payment-service notification-service)

helm_chart_path() {
  local module
  case "$1" in
    config-server|api-gateway) module="$1" ;;
    customer-service|product-service|order-service|payment-service|notification-service) module="${1%-service}" ;;
    *) echo "Unknown service: $1" >&2; return 2 ;;
  esac
  printf '%s/%s/helm/%s\n' "$root_dir" "$module" "$1"
}

validate_helm_render_arguments() {
  case "$1" in dev|test|production) ;; *) echo 'Unknown environment' >&2; return 2 ;; esac
  [[ "$2" =~ ^[a-z0-9][a-z0-9._:/-]*$ ]] || { echo 'Invalid registry prefix' >&2; return 2; }
  [[ "$3" =~ ^[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}$ ]] || { echo 'Invalid image tag' >&2; return 2; }
  if [[ "$1" == production && "$3" =~ ^(latest|dev|release-required)$ ]]; then
    echo 'Production requires a unique release tag, such as a Git commit SHA.' >&2
    return 2
  fi
}
