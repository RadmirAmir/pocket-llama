# Private video import in 4.1.3

This test APK is for direct installation. Keep it out of Play Console and
public release jobs. The Android application ID and signing identity are
unchanged. It uses the current Play model packs, chat, search and bundled
interpreter. Its one extra asset is `assets/video/personal.py`. The standard
Play inventory rejects that extra asset. A stale copy in Android's private
storage does not enable the feature.

## Import

Open Studio and choose **Video by link**, or share a single HTTPS video
link to Pocket Llama. Sharing fills a form without starting the network
transfer. Confirm that you have the rights to process the material and the
service permits retrieval. The [YouTube terms](https://www.youtube.com/static?template=terms)
cover downloading and automated access separately. A user-initiated action
does not establish permission.

- By default the importer requests the audio for transcription. Android
  decodes the encrypted input locally. The temporary source is removed
  after decoding. The original link remains available for navigation.
- **Save video to Downloads** also requests an AVC video track up to 480p.
  The importer checks the combined 512 MiB limit, and Android combines
  compatible AVC and AAC tracks without re-encoding. An explicit export
  is stored in `Download/Pocket Llama` outside the encrypted vault.
  Deleting a transcript does not delete an exported file. Cancellation
  removes partial data where possible. Android may defer removing an
  unpublished pending item if it kills the service mid-write.
- If no compatible video track is available, the importer continues with
  the audio and indicates that the MP4 could not be saved. Videos longer
  than six hours, live streams, playlists and protected media are unsupported.
  The downloader does not import cookies, sign in, run a JavaScript engine
  or retry an access challenge. The service may reject a public link.
  For your own uploads you can [save a copy with YouTube Studio](https://support.google.com/youtube/answer/56100?co=GENIE.Platform%3DAndroid&hl=en)
  and choose **Link a file** instead.

For a network job, the YouTube service and its delivery hosts see the
public IP address, video identifier and technical request headers.
Speech processing stays local. Metadata and media are separate requests,
and selecting MP4 can approximately double transfer time. No external
transcription service or hosted downloader is used.

## Build and verification

First build the normal, validated Play bundle locally. Generate an
**unsigned** universal APK with bundletool in an empty directory.
Before alignment and signing, run the following from the project root.

```sh
python -B scripts/stage-personal-apk.py work/bundle/universal.apk work/personal-unsigned.apk
zipalign -c -P 16 4 work/personal-unsigned.apk
python -B tests/test_personal_video.py
python -B tests/test_play_video.py
```

Use the existing local APK signing procedure. Check the signature and
verify that all original assets, DEX and native libraries still match the
validated bundle. The one extra asset must exactly match the adapter in
`distribution/personal/video`. Run the personal cases in
`scripts/test-play-ui.cjs` and `tests/PersonalVideoUrlTests.java`, then
check sharing, cancellation, low storage, MP4 playback and offline
transcription on Android with authorized media.
