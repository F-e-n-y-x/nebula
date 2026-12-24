#!/bin/bash
# Builds the static libcrypto that moonlight-core links, for every ABI, and puts it with its headers in openssl/.
# The streaming code needs AES-128 GCM and CBC and random bytes (PlatformCrypto.c), so most of OpenSSL is left out.
# Usage: ANDROID_NDK_HOME=<ndk 28> ./build-openssl.sh <empty work folder>
set -euo pipefail
VERSION=3.5.10  # 3.5 is supported until April 2030
SHA256=809c73022dfbda5dc7c6c6908cb838d59cbbace61c02f4e6b5cbf0b3c456ca03
OUT=$(cd "$(dirname "$0")" && pwd)/openssl
WORK=${1:?an empty work folder}
: "${ANDROID_NDK_HOME:?the NDK folder}"
export ANDROID_NDK_ROOT=$ANDROID_NDK_HOME
export PATH=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin:$PATH
OPTIONS=(no-shared no-tests no-apps no-docs no-module no-dso no-legacy no-engine no-stdio no-autoload-config no-ui-console
  no-tls no-dtls no-quic no-http no-comp no-cms no-cmp no-ct no-ocsp no-ts no-srp no-psk no-sock no-dgram
  no-ec no-dh no-dsa no-ml-dsa no-ml-kem no-slh-dsa no-sm2 no-sm3 no-sm4
  no-argon2 no-aria no-bf no-blake2 no-camellia no-cast no-chacha no-des no-idea no-md4 no-mdc2 no-ocb no-poly1305
  no-rc2 no-rc4 no-rmd160 no-scrypt no-seed no-siphash no-siv no-whirlpool)

cd "$WORK"
curl -sSLf -o openssl.tar.gz "https://github.com/openssl/openssl/releases/download/openssl-$VERSION/openssl-$VERSION.tar.gz"
echo "$SHA256  openssl.tar.gz" | sha256sum -c -
for pair in android-arm:armeabi-v7a android-arm64:arm64-v8a android-x86:x86 android-x86_64:x86_64; do
  target=${pair%%:*} abi=${pair##*:}
  mkdir "$abi"
  tar -xzf openssl.tar.gz -C "$abi" --strip-components=1
  # Joined with &&: "set -e" doesn't work inside a group that is followed by ||.
  (
    cd "$abi" &&
      ./Configure "$target" "${OPTIONS[@]}" -D__ANDROID_API__=21 -ffunction-sections -fdata-sections -fvisibility=hidden &&
      make -j"$(nproc)" build_generated &&
      make -j"$(nproc)" libcrypto.a &&
      llvm-strip --strip-debug libcrypto.a
  ) > "$abi.log" 2>&1 || { tail -n 30 "$abi.log"; exit 1; }
  mkdir -p "$OUT/$abi"
  cp "$abi/libcrypto.a" "$OUT/$abi/"
  echo "$abi $(stat -c %s "$OUT/$abi/libcrypto.a") bytes"
done
# opensslconf.h/configuration.h differ per ABI only in the word size, which nothing in PlatformCrypto.c uses.
cp arm64-v8a/include/openssl/*.h "$OUT/include/openssl/"
