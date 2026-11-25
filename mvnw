#!/usr/bin/env sh
set -eu

MAVEN_VERSION="3.9.9"
MAVEN_ZIP_URL="https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/${MAVEN_VERSION}/apache-maven-${MAVEN_VERSION}-bin.zip"
WRAPPER_DISTS="${HOME}/.m2/wrapper/dists/apache-maven-${MAVEN_VERSION}"
MAVEN_HOME="${WRAPPER_DISTS}/apache-maven-${MAVEN_VERSION}"
MVN_BIN="${MAVEN_HOME}/bin/mvn"

if [ ! -x "${MVN_BIN}" ]; then
    echo "[DIGIYAC mvnw] Bootstrapping Apache Maven ${MAVEN_VERSION}..."
    mkdir -p "${WRAPPER_DISTS}"
    ZIP_FILE="${WRAPPER_DISTS}/maven.zip"
    if command -v curl >/dev/null 2>&1; then
        curl -fsSL "${MAVEN_ZIP_URL}" -o "${ZIP_FILE}"
    elif command -v wget >/dev/null 2>&1; then
        wget -q "${MAVEN_ZIP_URL}" -O "${ZIP_FILE}"
    else
        echo "[DIGIYAC mvnw] Error: curl or wget is required." >&2
        exit 1
    fi
    unzip -q -o "${ZIP_FILE}" -d "${WRAPPER_DISTS}"
    rm -f "${ZIP_FILE}"
fi

exec "${MVN_BIN}" "$@"
