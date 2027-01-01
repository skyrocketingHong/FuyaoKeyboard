English | [简体中文](CI_ZH.md)

# Apple build automation

In GitHub Actions, run [Apple builds](../.github/workflows/apple.yml) with `all` and `verify` to check iPhone, iPad and Mac. Verification requires no signing credentials and consumes no distribution build number.

| Event | Result |
|---|---|
| Pull request changing Apple, shared inputs, version sources or workflows | Synthetic tests and unsigned builds. No signing environment or counter token. |
| Relevant push to main, beta or `beta/**`, or a matching vY.M.P-beta… tag | Checks followed by signed Beta archives in the protected apple-beta environment. |
| [Formal vY.M.P tag](../.github/workflows/apple-release.yml) | No path filter. The tag must match Versions.kt and its commit must be reachable from main. Tests and signed archives use separate jobs. Signing uses apple-release. |
| Manual | Select `all`, `ios` (includes iPadOS), `macos` or `simulator`. The simulator only supports `verify`. Both `beta` and `release` require a matching branch or tag as above. |

Branch and tag deletions skip the build. The workflow token has read-only repository access.

## Build checks and artifacts

Each job checks out the exact commit on GitHub’s [xcode-27 ARM64 image](https://github.com/actions/runner-images/blob/main/images/macos/xcode-27-arm64-Readme.md). It selects Xcode 27.2 (27B52) and checks the iPhoneOS, iPhoneSimulator and macOS 27.2 SDKs, Python 3.11 or later and [native dependency digests](Native/Dependencies.lock). The [environment check](scripts/ci-check.sh) trusts only the approved revision of `SFGiantBaker` on the disposable runner. When upgrading SF Giant, review the plug-in and binary dependencies before updating the [package lock](FuyaoKeyboard.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved) and the trusted fingerprint in the script.

Once shared tests pass, separate steps invoke the [build script](scripts/build.sh) for devices, simulators and Mac. Mobile builds verify iPhone and iPad support in both the app and extension. Mac builds unpack the installer and verify the settings app and input method. If a platform fails, the remaining selected platforms still run and signing is skipped. Actions retains available Swift xUnit reports and JSONL verification records in `apple-checks-…` for 14 days. Unsigned apps and installers stay on the runner. Tests requiring external models, knowledge packages or full input schemes appear as skipped.

Both channels share the `apple-signing` queue. The signing job checks out a fresh copy and checks the selected platforms’ signing configuration and native dependencies before reserving one number for the batch. It imports certificates into a temporary keychain and removes the profiles and keychain on exit. Actions retains the verified Xcode archive ZIPs, single Mac installer (PKG) for both apps, commit ID and SHA-256 checksums for 14 days. The workflow does not install apps, publish a release, submit to Apple, notarize software or change the formal release baseline.

## Protected configuration

Before enabling signing, configure required review and permitted branches or tags for the two environments. Restrict apple-release to formal tags. Approve only a reviewed commit and its workflow files. Set the following secrets separately in each environment.

| Secret | Purpose |
|---|---|
| APPLE_COUNTER_TOKEN | Fine-grained token restricted to this repository with Variables read and write. Used only for the shared counter. |
| APPLE_TEAM_ID | Apple Developer team identifier. |
| APPLE_CERTIFICATES_BASE64, APPLE_CERTIFICATES_PASSWORD | Base64-encoded password-protected PKCS#12 containing the channel’s signing identities and private keys, plus its password. |
| APPLE_IOS_IDENTITY, APPLE_MAC_IDENTITY | Xcode signing identity for each selected platform. Use Developer ID Application on Mac. |
| APPLE_INSTALLER_IDENTITY | Full Developer ID Installer identity from the Mac application team. Include it and its private key in the PKCS#12. |
| IOS_PROFILE_BASE64, EXTENSION_PROFILE_BASE64 | Separate base64 provisioning profiles for the iOS host and keyboard extension. |
| MAC_PROFILE_BASE64, IME_PROFILE_BASE64 | Separate base64 provisioning profiles for the macOS settings app and input method. |

Each profile must match its team, exact bundle identifier, App Group, Keychain groups and channel. The base identifier is `ing.fuyaoskyrocket.keyboard` for release or `ing.fuyaoskyrocket.keyboard.beta` for Beta. Append `.extension`, `.mac` and `.mac.inputmethod.Fuyao` to that base for the other three targets. Update IME_PROFILE_BASE64 in both channels to match the new input method identifier. Development profiles must include the intended test devices. Protect access to signed archives because they may contain provisioning data.

## Counter and recovery

Create the repository Actions variable `APPLE_BUILD_COUNTER` with `0 - 0` only before the first signed Apple batch. To migrate an existing counter, copy its verified `number anchor batch` value instead. Keep the variable shared by both environments and designate one writer. Before switching between CI and local signing, reconcile the last reserved number and release anchor. A local checkout does not automatically synchronize with GitHub.

[ci-counter.sh](scripts/ci-counter.sh) uses [the same allocator as local builds](scripts/reserve-build-number.py) and saves the number, anchor, batch, run ID, commit SHA and channel. It reads the record back before signing. A missing or malformed value, conflicting update or failed readback stops signing. Check the last valid record before recovering. Never reset the counter to reuse a number. A retry of the latest reservation reuses it only for the same run, channel and commit. If a later batch has taken the next number, start a new build.
