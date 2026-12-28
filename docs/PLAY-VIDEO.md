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

## YouTube links in the Play build

1. Choose **Transcribe video from a link** in Studio. Paste an HTTPS URL
   for a single public video or share it from another app. Pocket accepts
   watch, youtu.be and Shorts links. Sharing only fills the form.
2. Confirm that you may transcribe the material and that the service
   permits automated retrieval. Select **Download and transcribe**.
   No file attachment is needed for supported links.
3. Pocket requests metadata and the audio track directly from YouTube.
   If a separate track is unavailable, it may retrieve video with audio.
   Android decodes the audio on the device. Speech recognition, optional
   speaker separation and the summary run locally. The canonical watch URL
   is retained for timestamp navigation and exports.
4. **Save video to Downloads** is optional and off by default. It requests
   a separate AVC track up to 480p. With compatible audio, Pocket saves
   an MP4 outside the vault in Downloads/Pocket Llama. Deleting the
   recording leaves the MP4 in place. If export fails, Pocket can still
   transcribe the downloaded audio.

YouTube and its delivery hosts receive the IP address, requested video ID
and technical request data. Access can fail even for a public link. Playlists
as a group, current live streams, age-restricted and DRM-protected content
are unsupported. **Other import options** lets you use a permitted local
copy or a separate HTTPS file link from the creator. Neither alternative
fetches media from YouTube. Choosing **Back to direct download** restores
the original URL. Switching the source clears permission and MP4 export.

## Implementation

The [Play profile](../scripts/play_profile.py) includes both Python entry
points in the base module. The AAB and generated APK use the same code.

* For supported YouTube links, `PersonalVideo` selects the
  [YouTube adapter](../distribution/personal/video/personal.py) packaged
  as `assets/video/personal.py`. This historical filename is shared with
  the earlier personal APK. `VideoUrl.youtube` normalizes the address to a
  single watch URL. The adapter registers only yt-dlp's YouTube extractor,
  checks the ID, duration and media format and restricts media delivery to
  HTTPS Google Video hosts. It runs without a JavaScript runtime, account
  cookies, remote components, automatic updates or an external proxy.
  Each selected track uses one extraction. A four-byte big-endian size
  precedes the projected JSON metadata (at most 256 KiB) and the media in
  the same pipe. No signed CDN address crosses into the library. Sequential
  HTTPS ranges of up to 8 MiB must agree on offsets, length and total size.
  A complete HTTP 200 response is accepted only at offset zero. A transient
  read failure can resume from the next byte up to twice per track. Access
  denials, certificate errors and rate limits are never retried. A refusal,
  redirect outside the allowed domain or incomplete response aborts that
  track and the encrypted partial file is discarded.
* For ordinary HTTPS media, `PlayVideoPolicy` and the
  [Play launcher](../distribution/play/video/launcher.py) restrict
  destinations, redirects and downloads. The launcher uses the yt-dlp
  HTTPS handler and M3U8 attribute parser.
* `VideoImportService` rechecks the link and authorization on launch.
  The source and optional video track share a 512 MiB budget for MP4 export.
  Audio is limited to six hours. Encrypted temporary media is removed after
  successful audio decoding. Interrupted work can retain a completed
  download for a retry. Local file imports leave the original in place.

## Release checks

**Local testing only. Hold publication.** Permission for this commercial
distribution to retrieve and export YouTube media has not been established.
The [YouTube terms](https://www.youtube.com/static?template=terms) restrict
downloads and automated access separately. A confirmation in the app
does not establish the service's permission or rights to the recording.
Document the basis for each use before submission. A valid signature
and a successful download do not imply Google Play approval.

Google Play's [intellectual property policy](https://support.google.com/googleplay/android-developer/answer/9888072?hl=en)
and [device and network policy](https://support.google.com/googleplay/android-developer/answer/16559646?hl=en)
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
python3 -B tests/test_personal_video.py -v
mkdir -p build/play-video-policy-tests
javac --release 11 -encoding UTF-8 -d build/play-video-policy-tests \
  app/src/main/java/dev/pocketllama/core/PublicHost.java \
  app/src/main/java/dev/pocketllama/video/VideoUrl.java \
  app/src/main/java/dev/pocketllama/video/PlayVideoPolicy.java \
  tests/PlayVideoPolicyTests.java tests/PersonalVideoUrlTests.java
java -cp build/play-video-policy-tests PersonalVideoUrlTests
java -cp build/play-video-policy-tests PlayVideoPolicyTests
```

The Python tests use a synthetic HTTPS socket and the pinned transport.
Device checks must cover the packaged interpreter, an authorized link,
local file import, audio decoding, cancellation and a restart.
