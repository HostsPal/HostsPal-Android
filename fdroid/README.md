# F-Droid

`net.hostspal.android.yml` is the draft for [fdroiddata](https://gitlab.com/fdroid/fdroiddata). F-Droid builds the
flavor `fdroid`, which has no updater, and signs it with its own key. Switching between the two versions therefore
needs an uninstall; export the configuration first.

New versions are found by tags `v<version>`. Texts and changelogs come from `fastlane/metadata/android`.
