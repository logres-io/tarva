#!/usr/bin/env bash
# Publishes all `tarva-*` modules as one version to our own Maven repository: static files in a
# bucket with the S3 API.
#
#   MAVEN_S3_BUCKET=... AWS_ACCESS_KEY_ID=... AWS_SECRET_ACCESS_KEY=... scripts/publish-maven.sh 0.8.0
#
# MAVEN_S3_ENDPOINT is the address of the S3 API; leave it out for AWS itself.
set -euo pipefail

version="${1:?usage: publish-maven.sh <version>}"
: "${MAVEN_S3_BUCKET:?}"
root="$(cd "$(dirname "$0")/.." && pwd)"
group="io/logres/tarva"
bucket="s3://${MAVEN_S3_BUCKET}/${group}"
folder="$(mktemp -d)"
trap 'rm -rf "${folder}"' EXIT

export AWS_DEFAULT_REGION="${AWS_DEFAULT_REGION:-auto}"
# Other stores than AWS do not all know the newer checksums.
export AWS_REQUEST_CHECKSUM_CALCULATION=when_required
export AWS_RESPONSE_CHECKSUM_VALIDATION=when_required

s3() {
  aws ${MAVEN_S3_ENDPOINT:+--endpoint-url "${MAVEN_S3_ENDPOINT}"} s3 "$@"
}

# The bill of materials goes last, so if it is there the version is complete. A version never
# changes once people can use it.
if [ -n "$(s3 ls "${bucket}/tarva-bom/${version}/" || true)" ]; then
  echo "Version ${version} is already published; leaving it as it is"
  exit 0
fi

# Gradle adds the version to the lists of versions that are there.
mkdir -p "${folder}/${group}"
s3 cp "${bucket}/" "${folder}/${group}/" --recursive --only-show-errors \
  --exclude '*' --include '*/maven-metadata.xml*'

(cd "${root}/java" && ./gradlew --console=plain --no-configuration-cache \
  "-Ptarva.version=${version}" "-PlogresMavenFolder=${folder}" \
  publishAllPublicationsToLogresRepository)

s3 cp "${folder}/${group}/" "${bucket}/" --recursive --only-show-errors \
  --exclude '*/maven-metadata.xml*' --exclude 'tarva-bom/*' \
  --cache-control 'public, max-age=31536000, immutable'
s3 cp "${folder}/${group}/tarva-bom/" "${bucket}/tarva-bom/" --recursive --only-show-errors \
  --exclude '*maven-metadata.xml*' \
  --cache-control 'public, max-age=31536000, immutable'
s3 cp "${folder}/${group}/" "${bucket}/" --recursive --only-show-errors \
  --exclude '*' --include '*/maven-metadata.xml*' --cache-control 'public, max-age=300'
echo "Published ${version}"
