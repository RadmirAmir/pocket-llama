# Video links in the Google Play build

The Play build accepts a link as the source of a transcription. The user must
have the rights to process the material and permission from the service for
automated retrieval. The app stores that confirmation with the individual job.
An old job without it cannot silently start a new network transfer.

## Supported links

* A public HTTPS audio or video file on port 443, including a URL without an
  extension. The response must look like supported media. A file extension
  alone is insufficient. Android's installed codecs determine what can be
  decoded.
* A page containing one explicit same-host HTML `<a download>` link. Ordinary
  embedded players and JavaScript are never evaluated.
* A completed, unencrypted HLS playlist with discrete segments. The importer
  prefers an audio rendition, then the lowest-bandwidth variant. Live video,
  encrypted playlists, byte-range HLS and multi-map playlists are unsupported.
* A PeerTube watch, share or embed URL. The
  [PeerTube API](https://docs.joinpeertube.org/api-rest-reference/api/video.html)
  must report the corresponding public video, `downloadEnabled` set to true
  and an explicit `fileDownloadUrl`. The instance's own rules still apply.
* A [Wikimedia Commons file page](https://commons.wikimedia.org/wiki/Commons:Reusing_content_outside_Wikimedia)
  using `/wiki/File:…`. Pocket follows the official
  [file redirect](https://www.mediawiki.org/wiki/Help:Linking_to_files).
  Check the attribution and reuse requirements on the file page.

For YouTube and other file-only services, the user can attach a file they
already have permission to use. Pocket keeps the source link for navigation
and timestamp links where supported. It makes no metadata or media request
to the blocked host. Owning a video alone does not establish permission for
automated access under the [YouTube terms](https://www.youtube.com/static?template=terms).

## Implementation

`PlayVideoPolicy` routes known restricted services to the local file picker.
`VideoImportService` rechecks the URL and authorization on each launch.
The Play-only `distribution/play/video/launcher.py` runs in the bundled
CPython child process. It uses the pinned yt-dlp HTTPS request handler and
M3U8 attribute parser. It never dispatches to the yt-dlp command line,
site extractors, challenge solvers, package managers or update mechanisms.
Every redirect and media request passes the same destination checks.
The HTTPS opener omits ambient cookies, proxies, automatic redirects and
content decompression. Each DNS resolution is filtered at connection time.

Inspection and transfer are separate GET operations. The media host and
its delivery hosts receive network requests. The child emits bounded metadata
or media bytes to the private parent process and only fixed diagnostic codes
on failure. Pocket stores downloaded media in encrypted temporary files and
removes the completed source after successful audio decoding. A completed
source can remain available for a decode retry. Limits are 512 MiB per
transfer and six hours of audio. Protect source links in user-requested
exports, especially if they include access tokens.

## Release checks

Google Play's [intellectual property policy](https://support.google.com/googleplay/android-developer/answer/9888072?hl=en)
and [device and network policy](https://support.google.com/googleplay/android-developer/answer/9888379?hl=en)
cover the app, integrated code and listing. Demonstrate with authorized media
on an authorized host. The domain list is a conservative routing aid. No
automated check establishes all rights or determines every site's terms.
Review supported services and licenses before release. Include the
user-initiated transfer and cancellation in the Play Console foreground
service declaration and demo. Verify the
[Android dataSync timeout](https://developer.android.com/develop/background-work/services/fgs/timeout)
and recovery on a device.

Run the host checks after preparing the pinned video dependencies.

```sh
python3 -B tests/test_play_video.py -v
mkdir -p build/play-video-policy-tests
javac --release 11 -encoding UTF-8 -d build/play-video-policy-tests \
  app/src/main/java/dev/pocketllama/core/PublicHost.java \
  app/src/main/java/dev/pocketllama/video/VideoUrl.java \
  app/src/main/java/dev/pocketllama/video/PlayVideoPolicy.java \
  tests/PlayVideoPolicyTests.java
java -cp build/play-video-policy-tests PlayVideoPolicyTests
```

The Python tests use a synthetic HTTPS socket and the pinned transport.
Device checks must cover the packaged interpreter, an authorized link,
local file import, audio decoding, cancellation and a restart.
