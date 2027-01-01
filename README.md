# HostsPal for Android

Blocks ads, trackers and malware sites on the whole phone, in apps and browsers, without root.

[Website and download](https://www.hostspal.net) · [HostsPal for Windows](https://github.com/HostsPal/HostsPal)

## How it works

HostsPal runs a local VPN that carries only DNS queries. All other traffic stays outside, so battery use is low.
Blocked names get `0.0.0.0`, everything else goes to the DNS server you choose (default: Cloudflare 1.1.1.2),
encrypted with DNS over TLS where the server offers it. Names of the home network, such as `fritz.box`, go to
your router.

There is no tracking and no account. Only DNS queries, list downloads and the update check leave the phone.

## Features

- Blocklists from URLs (hosts format, domain lists, wildcards, simple adblock rules), updated about every 24 hours
- Own entries: block a name or point it to an address
- Whitelist, including subdomains
- Apps that bypass the filter; Android Auto and the Google services it needs do so by default
- Log of blocked hosts, off by default, with one-tap allow
- Pause for 5 minutes or 1 hour, quick settings tile, on again after a restart
- Export and import, light and dark theme
- English, German, Spanish, French, Italian, Dutch, Polish and Portuguese

Own entries come before the whitelist, the whitelist before the blocklists.

## Limits

- Android allows only one VPN at a time.
- Android's *Private DNS* must be *Off* or *Automatic*, and browsers must not use their own secure DNS provider.
- Ads from the same domain as the content, such as YouTube ads, cannot be blocked by DNS.
- Leave *Block connections without VPN* off.

## Installation and updates

HostsPal needs Android 8 or later and is not in the Play Store. Download the APK from the website or from the
[releases](https://github.com/HostsPal/HostsPal-Android/releases), open it and allow the installation. Then switch HostsPal on and confirm the VPN request.
In [Obtainium](https://github.com/ImranR98/Obtainium), add `https://github.com/HostsPal/HostsPal-Android`.

Once a day HostsPal looks for a new version. It only installs its own updates, with a matching checksum and the same
signing key, and only if you allow it.

## Build

Needs JDK 17 and the Android SDK (platform 35).

```
gradlew testDebugUnitTest assembleRelease
```

- Release builds are signed if `keystore.properties` names a keystore (`storeFile`, `storePassword`, `keyAlias`,
  `keyPassword`), otherwise they are unsigned.
- `publish.ps1` builds the signed APK and the `latest.json` for the updater.

## License

[MIT](LICENSE). Third-party components: [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md). The blocklists come from
their publishers and are not part of HostsPal.
