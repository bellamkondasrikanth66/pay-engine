# All images of a release, for both kinds of processors, in one build. See docs/cicd/release-management.md.
# ./scripts/release.sh build calls this; a build for this computer alone uses docker-compose.deploy.yml.
#
# The stages that compile Java and the page are the same for every image and run once, on the processor of the builder.
# Kafka, PostgreSQL and Redis are the official images with corrections, see docs/adr/046-corrected-images-of-others.md.

variable "REGISTRY" {}
variable "VERSION" {}
variable "COMMIT" {}
# The time of the commit and not of the build, so that the same commit gives the same files.
variable "CREATED" {}
# The day whose Alpine packages are used, so that an old cache cannot hide corrections.
variable "PACKAGES_OF" { default = formatdate("YYYY-MM-DD", timestamp()) }
variable "SOURCE" { default = "" }
variable "PLATFORMS" { default = "linux/amd64,linux/arm64" }
# For example "type=gha" in a workflow. Empty for no shared cache.
variable "CACHE_FROM" { default = "" }
variable "CACHE_TO" { default = "" }

function "labels" {
  params = [name]
  result = {
    "org.opencontainers.image.title"    = "payengine/${name}"
    "org.opencontainers.image.version"  = VERSION
    "org.opencontainers.image.revision" = COMMIT
    "org.opencontainers.image.created"  = CREATED
    "org.opencontainers.image.source"   = SOURCE
  }
}

target "image" {
  context    = "."
  platforms  = split(",", PLATFORMS)
  args       = { PACKAGES_OF = PACKAGES_OF }
  attest     = ["type=sbom", "type=provenance,mode=max"]
  cache-from = CACHE_FROM == "" ? [] : [CACHE_FROM]
  cache-to   = CACHE_TO == "" ? [] : [CACHE_TO]
}

group "default" {
  targets = ["web", "service", "other"]
}

target "web" {
  inherits   = ["image"]
  dockerfile = "infrastructure/docker/web.Dockerfile"
  labels     = labels("web")
  tags       = ["${REGISTRY}/web:${VERSION}", "${REGISTRY}/web:sha-${COMMIT}"]
}

target "service" {
  inherits = ["image"]
  name     = service.name
  matrix = {
    service = [
      { name = "api-gateway", port = "8080" },
      { name = "account-service", port = "8081" },
      { name = "payment-service", port = "8082" },
      { name = "ledger-service", port = "8083" },
      { name = "fraud-service", port = "8084" },
      { name = "notification-service", port = "8085" },
      { name = "reconciliation-service", port = "8086" },
    ]
  }
  dockerfile = "infrastructure/docker/service.Dockerfile"
  args       = { SERVICE = service.name, PORT = service.port }
  labels     = labels(service.name)
  tags       = ["${REGISTRY}/${service.name}:${VERSION}", "${REGISTRY}/${service.name}:sha-${COMMIT}"]
}

target "other" {
  inherits   = ["image"]
  name       = other
  matrix     = { other = ["kafka", "postgres", "redis"] }
  dockerfile = "infrastructure/docker/${other}.Dockerfile"
  labels     = labels(other)
  tags       = ["${REGISTRY}/${other}:${VERSION}", "${REGISTRY}/${other}:sha-${COMMIT}"]
}
