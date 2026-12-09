#!/bin/sh
# Xcode build phase of the iOS app target: copies the embedded Python runtime into the bundle.
# Inputs are prepared next to the source tree by scripts/prepare_ios.py (../python).
# Layout in the app: Frameworks/Python.framework, python/lib (stdlib), python/app_packages,
# python/app. Binary modules become frameworks, as the App Store requires (.fwork stubs).
set -eu

RUNTIME="$PROJECT_DIR/../python"
APP="$TARGET_BUILD_DIR/$WRAPPER_NAME"
DEST="$APP/python"
FRAMEWORKS="$APP/Frameworks"

case "$PLATFORM_NAME" in
  iphonesimulator) SLICE=ios-arm64_x86_64-simulator ;;
  iphoneos) SLICE=ios-arm64 ;;
  *) echo "error: no embedded Python for $PLATFORM_NAME" >&2; exit 1 ;;
esac
# The binary wheels are arm64 only; an x86_64 simulator build runs without the mesh runtime.
ARCH=arm64

SIGN_IDENTITY=""
if [ "${CODE_SIGNING_ALLOWED:-NO}" = "YES" ] && [ -n "${EXPANDED_CODE_SIGN_IDENTITY:-}" ]; then
  SIGN_IDENTITY="$EXPANDED_CODE_SIGN_IDENTITY"
fi

sign() {
  if [ -n "$SIGN_IDENTITY" ]; then
    /usr/bin/codesign --force --sign "$SIGN_IDENTITY" ${OTHER_CODE_SIGN_FLAGS:-} --timestamp=none \
      --preserve-metadata=identifier,entitlements,flags --generate-entitlement-der "$1"
  fi
}

# Start clean: frameworks made from Python modules carry a .origin file.
for framework in "$FRAMEWORKS"/*.framework; do
  if [ -d "$framework" ] && ls "$framework"/*.origin >/dev/null 2>&1; then rm -rf "$framework"; fi
done
rm -rf "$DEST" "$FRAMEWORKS/Python.framework"
mkdir -p "$DEST/lib" "$FRAMEWORKS"

EXCLUDE="$RUNTIME/stdlib-exclude.txt"
rsync -a --exclude-from="$EXCLUDE" "$RUNTIME/Python.xcframework/lib/" "$DEST/lib/"
rsync -a --exclude-from="$EXCLUDE" "$RUNTIME/Python.xcframework/$SLICE/lib-$ARCH/" "$DEST/lib/"
rsync -a --exclude 'Headers' "$RUNTIME/Python.xcframework/$SLICE/Python.framework" "$FRAMEWORKS/"
rsync -a --exclude '__pycache__/' "$RUNTIME/app_packages-$PLATFORM_NAME/" "$DEST/app_packages/"
rsync -a --exclude '__pycache__/' "$RUNTIME/app/" "$DEST/app/"
sign "$FRAMEWORKS/Python.framework"

# Moves one extension module into Frameworks/<dotted.name>.framework, leaving a .fwork stub
# that CPython's AppleFrameworkLoader follows.
install_module() {
  so="$1"; base="$2"
  relative="${so#$APP/}"
  inside="${so#$DEST/$base/}"
  name=$(echo "${inside%%.*}" | tr '/' '.')
  framework="$FRAMEWORKS/$name.framework"
  mkdir -p "$framework"
  cp "$RUNTIME/Python.xcframework/build/iOS-dylib-Info-template.plist" "$framework/Info.plist"
  plutil -replace CFBundleExecutable -string "$name" "$framework/Info.plist"
  plutil -replace CFBundleIdentifier -string "$(echo "$PRODUCT_BUNDLE_IDENTIFIER.$name" | tr '_' '-')" "$framework/Info.plist"
  mv "$so" "$framework/$name"
  echo "Frameworks/$name.framework/$name" > "${so%.so}.fwork"
  echo "${relative%.so}.fwork" > "$framework/$name.origin"
  sign "$framework"
}

find "$DEST/lib/python3.13/lib-dynload" -name '*.so' | while read -r so; do install_module "$so" lib/python3.13/lib-dynload; done
find "$DEST/app_packages" -name '*.so' | while read -r so; do install_module "$so" app_packages; done
