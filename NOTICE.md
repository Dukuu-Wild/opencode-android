# Third-party components & licenses

The **source code in this repository is MIT-licensed** (see `LICENSE`).

The distributed **APK also bundles third-party binaries that are NOT stored in this repo**
(they are fetched/built at package time by `ci/` scripts and are git-ignored). Each keeps its
own license:

| Component | Source | License |
|---|---|---|
| proot (static, aarch64) | github.com/green-green-avk/build-proot-android, github.com/termux/proot | GPL-2.0 |
| busybox / coreutils / git / bash (Alpine rootfs) | alpinelinux.org packages | GPL-2.0 / GPL-3.0 / MIT / mixed per package |
| Alpine Linux minirootfs | alpinelinux.org | mixed (per package) |
| OpenCode (`opencode-linux-arm64-musl`) | github.com/sst/opencode | MIT (verify current upstream) |

**GPL compliance:** the GPL components are separate executables invoked by the app (mere
aggregation), so they do not change the MIT license of this project's own code. Distributing an
APK that contains them requires offering their corresponding source — satisfied by the upstream
project repositories plus the reproducible build recipe in `ci/build-rootfs.sh` and
`ci/fetch-proot.sh`. Keep this NOTICE and a link to the sources with any binary distribution
(e.g., on the GitHub Releases page and an in-app "About / Licenses" screen).
