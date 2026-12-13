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

## The daily counter

Google does not let an app read what is left of a free key's daily allowance, so the app counts
what it sends and shows it on the input screen, for the key that is in use: which key it is
(the built-in one, or "ending in ABCD" for a key pasted in), then "Requests sent today: 3 of 20".
Each key keeps its own count and its own midnight, so a second Google account's key starts at
zero and spending one key never touches the other's number. The free tier
allows 20 model requests a day, and a long book spends several (100 pages per part, plus one
merge), so the counter warns him before he starts a big one. The count turns over at midnight
Pacific time, which is when Google resets the quota, not at the phone's local midnight. It
counts every request the app sends, retries included, and it survives a restart. It is the
app's own count, so Google's usage page is the authority if the two disagree.

## The transcript tab

For an audio or video file the result screen has two tabs: Digest (summary, key points,
flashcards, quiz) and Transcript, the complete words of the recording, scrollable and copyable
with a Copy button. Audio is transcribed in 15 minute windows, so an hour long lecture comes
back whole instead of in one answer that might run out of room. If a recording is longer than
eight windows, or a window hits the length limit, the app says so at the top of the transcript
tab rather than stopping mid sentence without a word. Every transcript window is a request, so
it shows up in the daily counter.

## Current limits

- The free tier allows 20 model requests a day, so a long book spends several of them.
- YouTube input works for public videos only. The free tier allows 8 hours of YouTube per day.
- A book is read in parts of 100 pages, so a 300 page book costs 4 requests. Books past
  1000 pages are trimmed, and the digest says which pages it covered.
- Long videos and long recordings run as background jobs, so the app waits as long as it takes.
- The mind map is not built yet. Summary, key points, flashcards and quiz are.
