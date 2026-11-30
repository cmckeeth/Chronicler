# Chronicler's Android app on Blackbird Apps: builds the signed APK into /out. Runs from the repo's
# root in the container made by .blackbird/Dockerfile. Blackbird Apps sets VERSION and mounts /secrets
# (debug.keystore, this Mac's Android debug key) and /cache (kept between builds).
# The server isn't built or deployed here: it's run by hand on blackbird-mini.
set -euo pipefail
export GRADLE_USER_HOME=/cache/gradle

major=${VERSION%%.*}; rest=${VERSION#*.}; minor=${rest%%.*}; count=${VERSION##*.}
code=$((major * 1000000 + minor * 10000 + count))
sed -i "s|versionName = \".*\"|versionName = \"$VERSION\"|; s|versionCode = .*|versionCode = $code|" android/app/build.gradle.kts

# Signed with the key that signed the builds already on Corbin's phone, so new builds install over them.
export CHRONICLER_KEYSTORE=/secrets/debug.keystore
test -s "$CHRONICLER_KEYSTORE" || { echo "Put Chronicler's signing key at data/secrets/Chronicler/debug.keystore"; exit 1; }

(cd android && ./gradlew assembleDebug --no-daemon)

apk=android/app/build/outputs/apk/debug/app-debug.apk
apksigner=$(ls "$ANDROID_HOME"/build-tools/*/apksigner | sort -V | tail -1)
actual=$("$apksigner" verify --print-certs "$apk" | grep -m1 'SHA-256' | awk '{print $NF}')
echo "Signed with $actual"
test "$actual" = 5282f867f0a1e1325d4d58eb8d3ad1d613c635defd424047880e6a36e15b6fe3
cp "$apk" "/out/Chronicler-v$VERSION.apk"
