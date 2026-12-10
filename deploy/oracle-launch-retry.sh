#!/usr/bin/env bash
# Keeps trying to create the Revolutions VM on Oracle's free Ampere (ARM) shape until capacity frees up.
# Run it in Oracle Cloud Shell (the >_ icon in the console's top bar), which already has the OCI CLI
# signed in. Stop it with Ctrl+C.
#
#   1. Upload your SSH public key to Cloud Shell (gear menu > Upload), e.g. revolutions-prod.pub
#   2. bash oracle-launch-retry.sh                       (or: curl -fsSLO <raw URL of this file>)
#
# Settings (environment variables, all optional):
#   REGION=us-chicago-1  SSH_KEY_FILE=~/revolutions-prod.pub  SHAPES="2:12 1:6"  INTERVAL=120
#   COMPARTMENT_ID (default: the tenancy root)  SUBNET_ID (default: the first public subnet found)
#
# Each round tries every availability domain, first with 2 OCPUs / 12 GB, then 1 OCPU / 6 GB.
# It stops on success, or on any error other than "out of capacity", so a wrong setting can't loop.
set -uo pipefail

REGION=${REGION:-us-chicago-1}
SSH_KEY_FILE=${SSH_KEY_FILE:-$HOME/revolutions-prod.pub}
SHAPES=${SHAPES:-"2:12 1:6"}
INTERVAL=${INTERVAL:-120}
NAME=revolutions-prod
SHAPE=VM.Standard.A1.Flex
COMPARTMENT_ID=${COMPARTMENT_ID:-${OCI_TENANCY:-}}

oci_() { oci --region "$REGION" "$@"; }
die() { echo "ERROR: $*" >&2; exit 1; }

[ -n "$COMPARTMENT_ID" ] || die "Set COMPARTMENT_ID (outside Cloud Shell there's no OCI_TENANCY)."
[ -f "$SSH_KEY_FILE" ] || die "No SSH public key at $SSH_KEY_FILE. Upload one, or set SSH_KEY_FILE."
grep -q '^ssh-' "$SSH_KEY_FILE" || die "$SSH_KEY_FILE doesn't look like a public key (.pub)."

# Don't make a second VM if an earlier run already succeeded.
existing=$(oci_ compute instance list --compartment-id "$COMPARTMENT_ID" --display-name "$NAME" --all \
  --query 'data[?"lifecycle-state"!=`"TERMINATED"` && "lifecycle-state"!=`"TERMINATING"`].id | [0]' --raw-output 2>/dev/null)
[ -z "$existing" ] || [ "$existing" = null ] || die "$NAME already exists ($existing)."

if [ -z "${SUBNET_ID:-}" ]; then
  SUBNET_ID=$(oci_ network subnet list --compartment-id "$COMPARTMENT_ID" --all \
    --query 'data[?"prohibit-public-ip-on-vnic"==`false` && "lifecycle-state"==`"AVAILABLE"`].id | [0]' --raw-output)
  [ -n "$SUBNET_ID" ] && [ "$SUBNET_ID" != null ] || die "No public subnet. In the console: Networking >
  Virtual cloud networks > Start VCN Wizard > 'Create VCN with Internet Connectivity' (name it
  revolutions-vcn), then run this again."
fi

IMAGE_ID=$(oci_ compute image list --compartment-id "$COMPARTMENT_ID" --operating-system "Canonical Ubuntu" \
  --operating-system-version "24.04" --shape "$SHAPE" --sort-by TIMECREATED --sort-order DESC --all \
  --query 'data[?!contains("display-name", `"Minimal"`)].id | [0]' --raw-output)
[ -n "$IMAGE_ID" ] && [ "$IMAGE_ID" != null ] || die "No Ubuntu 24.04 ARM image found in $REGION."

mapfile -t ADS < <(oci_ iam availability-domain list --compartment-id "$COMPARTMENT_ID" \
  --query 'data[].name' --raw-output | tr -d '[]", ' | grep .)
[ "${#ADS[@]}" -gt 0 ] || die "No availability domains found."

echo "Region $REGION, subnet $SUBNET_ID"
echo "Image $IMAGE_ID"
echo "Availability domains: ${ADS[*]}; shapes (OCPUs:GB): $SHAPES; every ${INTERVAL}s. Ctrl+C to stop."

round=0
while true; do
  round=$((round + 1))
  for size in $SHAPES; do
    ocpus=${size%%:*}; mem=${size##*:}
    for ad in "${ADS[@]}"; do
      printf '%s  round %d  %s  %s OCPU / %s GB ... ' "$(date '+%H:%M:%S')" "$round" "$ad" "$ocpus" "$mem"
      out=$(oci_ compute instance launch \
        --compartment-id "$COMPARTMENT_ID" --availability-domain "$ad" --display-name "$NAME" \
        --shape "$SHAPE" --shape-config "{\"ocpus\": $ocpus, \"memoryInGBs\": $mem}" \
        --image-id "$IMAGE_ID" --subnet-id "$SUBNET_ID" --assign-public-ip true \
        --boot-volume-size-in-gbs 100 --ssh-authorized-keys-file "$SSH_KEY_FILE" 2>&1)
      if [ $? -eq 0 ]; then
        echo "CREATED"
        echo "$out" | grep -E '"(id|lifecycle-state)"' | head -2
        echo "Done. Find its public IP on the instance page in the console (it takes a minute to start)."
        exit 0
      elif grep -qi 'out of host capacity\|OutOfCapacity' <<<"$out"; then
        echo "out of capacity"
      elif grep -qi 'TooManyRequests' <<<"$out"; then
        echo "rate limited, waiting 5 minutes"; sleep 300
      else
        echo "FAILED"; echo "$out" >&2
        exit 1
      fi
    done
  done
  sleep "$INTERVAL"
done
