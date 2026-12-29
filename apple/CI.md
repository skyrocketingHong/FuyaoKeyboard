English | [简体中文](CI_ZH.md)

# Apple build automation

[Apple builds](../.github/workflows/apple.yml) checks the exact commit with Xcode 27.2 (27B52) on GitHub’s [xcode-27 ARM64 image](https://github.com/actions/runner-images/blob/main/images/macos/xcode-27-arm64-Readme.md). It verifies the iPhoneOS, iPhoneSimulator and macOS 27.2 SDKs and [native dependency digests](Native/Dependencies.lock). A missing version fails the job.

| Event | Result |
|---|---|
| Pull request changing Apple, shared inputs, version sources or workflows | Synthetic tests and unsigned builds. No signing environment or counter token. |
| Relevant push to main, beta or `beta/**`, or a matching vY.M.P-beta… tag | Checks followed by signed Beta archives in the protected apple-beta environment. |
| [Formal vY.M.P tag](../.github/workflows/apple-release.yml) | No path filter. The tag must match Versions.kt and its commit must be reachable from main. Tests and signed archives use separate jobs. Signing uses apple-release. |
| Manual | Select all, ios, macos or simulator. The default verify channel builds without signing. The simulator only supports verify. Beta and release require a matching branch or tag as above. |

Repository permissions for the workflow token are read-only. Both signing jobs share the apple-signing queue. The signed job checks out a fresh copy, verifies dependencies, reserves one build number and imports the selected channel’s certificates into a temporary keychain. It removes the profiles and keychain on exit. The common [build script](scripts/build.sh) validates the output before packaging. Signed Mac builds provide a single PKG containing the settings app and input method. Actions retains the installer, ZIP archives, commit ID and SHA-256 checksums for 14 days. Unsigned checks inspect the payload without uploading it. The workflow does not install applications, publish a release, submit to Apple, notarize software or change the formal release baseline.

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
