---
type: Guide
title: Releases
description: How a release is numbered, signed and checked before it is published.
status: stable
tags: [release, signing, contribution]
---

# Releases

A release is two APKs: `play` and `full`. Both carry the same application id and the same signature, so a phone holds one of them at a time.

## The key

Android installs an update only when it has the signature of the version on the phone. All releases are therefore signed with one key, for good. If the key is lost, people have to uninstall and lose what they did not back up.

The maintainer holds the key outside this repository: a PKCS12 file and a `keystore.properties` next to it with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Never commit, print or log either one.

The certificate of the release key has this SHA-256 digest. Anyone can compare a download with it:

```
0dff500ad8342687d67f238a9c1074ab2c1d03ccb33369c5c0dc8a34ccf7b8ab
```

## Steps

1. Raise `versionCode` by one and set `versionName` in `android/app/build.gradle.kts`. Android refuses an update whose `versionCode` is lower.
2. Run `make check`.
3. Run `CABOOSE_SIGNING=<path to keystore.properties> make build/release`. Without `CABOOSE_SIGNING` the APKs come out unsigned, with `unsigned` in their names.
4. Leave `CABOOSE_REPORT_TO` and `caboose.reportTo` unset, so that [reports](../usage/build-and-run.md#address-for-reports) go to the address in the source.
5. Check each APK with `apksigner verify --print-certs`. The digest must be the one above.
6. Install it over the previous release on a phone and open it. Chats and sign-ins must still be there.

## From a debug build

A debug build has another signature, so the first release does not install over it. Make a backup in Settings, uninstall the debug build, install the release and restore the backup. Sign-ins are not in a backup, see [backup and restore](../usage/backup-and-restore.md).
