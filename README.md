# Lecture Digest

Paste a YouTube link, pick a PDF, pick a lecture recording, or paste your notes. The app sends
that material to the Gemini API and shows back a written summary, key points, flashcards and a
short multiple choice quiz.

## How the YouTube link works

The link is passed to Gemini as a URL. Gemini fetches and understands the video on its side.
This app contains no video download, no scraping and no audio extraction, so when Gemini
refuses a video (private, unlisted, region blocked, over the daily limit) the app shows the
error and stops. There is no fallback path.

## The Gemini API key

The key is never stored in this repository. Two routes, either is enough:

1. **Build time (GitHub Actions secret).** Add a repository secret named `GEMINI_API_KEY`
   under Settings, Secrets and variables, Actions. The workflow passes it to Gradle, which
   writes it into `BuildConfig`. The key then ships inside the APK, so treat that APK as
   private and rebuild from the secret when the key changes.
2. **On the phone.** Paste the key into the app's "Gemini API key" field once. It is kept in
   the app's private storage on that device and reused on the next launch.

A key is created at https://aistudio.google.com/apikey. If neither route supplies a key the
app builds and installs fine, it just asks for the key before the first digest.

## Configuration

`app/src/main/java/com/mohamed/lecturedigest/Config.kt` holds the model name, the endpoint,
the inline size limit and the instructions sent to Gemini. Change the digest format there.

## Building

Push to `main`, or run the `Build APK` workflow by hand. The workflow builds
`app-release.apk`, names it after the app and version, uploads it as a workflow artifact and
publishes it as a GitHub release asset.

## Current limits

- Files are sent inline, so a single PDF, audio or video file must stay under 14 MB.
- YouTube input works for public videos only. The free tier allows 8 hours of YouTube per day.
- The mind map is not built yet. Summary, key points, flashcards and quiz are.
