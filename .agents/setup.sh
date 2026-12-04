#!/usr/bin/env bash
set -euo pipefail

# Ensure ANDROID_HOME points to the preinstalled Android SDK when present.
if [ -z "${ANDROID_HOME:-}" ] && [ -d "/opt/android-sdk" ]; then
  export ANDROID_HOME="/opt/android-sdk"
fi

# Configure a Gradle init script redirecting Maven Central to Google's mirror
# to avoid HTTP 429 rate limits on shared cloud VM egress IPs.
mkdir -p "$HOME/.gradle/init.d"
cat <<'EOF' > "$HOME/.gradle/init.d/maven-central-mirror.gradle"
def rewriteRepos = { RepositoryHandler repos ->
    repos.all { ArtifactRepository repo ->
        if (repo instanceof MavenArtifactRepository) {
            def url = repo.url?.toString()
            if (url != null && (
                url.startsWith("https://repo.maven.apache.org/maven2") ||
                url.startsWith("https://repo1.maven.org/maven2")
            )) {
                repo.setUrl("https://maven-central.storage-download.googleapis.com/maven2")
            }
        }
    }
}

gradle.beforeSettings { settings ->
    rewriteRepos(settings.pluginManagement.repositories)
    rewriteRepos(settings.dependencyResolutionManagement.repositories)
}

gradle.allprojects { project ->
    rewriteRepos(project.buildscript.repositories)
    rewriteRepos(project.repositories)
}
EOF

# Verify PC bridge unit tests (Python standard library only).
python3 -m unittest discover -s bridge -v

# Pre-warm the Gradle wrapper and dependency cache, then verify unit tests and debug APK build.
chmod +x ./gradlew
./gradlew testDebugUnitTest assembleDebug --no-daemon --console=plain
