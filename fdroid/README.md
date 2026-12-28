# F-Droid

`net.hostspal.android.yml` is the draft for [fdroiddata](https://gitlab.com/fdroid/fdroiddata). F-Droid builds the
flavor `fdroid`, which has no updater. Not submitted yet: F-Droid asks for six months of public development, which is
July 2027, or proof of users.

Before submitting:

- Set version, version code and the full commit hash of the tag `v<version>` in the draft; no tag names there.
- Reproducible build: attach the signed APK of the flavor `fdroid` to the GitHub release and add `Binaries` and
  `AllowedAPKSigningKeys`. F-Droid then keeps our signature, and users can switch versions without an uninstall.
  This cannot be changed later.

New versions are found by tags. Texts, screenshots and changelogs come from `fastlane/metadata/android`.
