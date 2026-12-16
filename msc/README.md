# msc — MediaServiceCore (vendored)

Source of [HydeYYHH/MediaServiceCore](https://github.com/HydeYYHH/MediaServiceCore) v1.0.1 (`common`
module, branch `ytm`), GPL-3.0, kept in this repository so MinTube can fix it directly. Packages are
unchanged (`com.liskovsoft.youtubeapi.videoinfo.V2`).

Local changes on top of v1.0.1 are listed in the git history of this folder (`git log -- msc`).

## App tests parked after the v1.0.1 move

v1.0.1 accepts only the response envelopes YouTube really sends, and it signs in with web cookies
instead of TV OAuth. About 70 app unit tests still use the short v1.0.0-era JSON fixtures or TV/OAuth
assumptions; they are marked `@Ignore("MSC v1.0.1 accepts only real YouTube envelopes ...")` until
their fixtures are rewritten (`grep -rn "MSC v1.0.1 accepts only" app/src/test`). Search fixtures can
use `WebFixtures.search` in `app/src/test/.../data/media`.
