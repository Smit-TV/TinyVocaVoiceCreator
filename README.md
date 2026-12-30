# Tiny Voca Voice Creator

[Русская версия](README.ru.md) · [Kaggle guide](docs/kaggle.md)

An Android app that makes a new voice for [Tiny Voca Fast](https://github.com/Smit-TV/TinyVocaAndroid), the offline
text-to-speech engine. Read 20 sentences, choose old recordings, or describe a voice in words. The heavy work runs on
your own free [Kaggle](https://www.kaggle.com) account, so you need no powerful computer. The finished voice then works
on your phone without the internet, also with TalkBack.

**This is a beta.** All three ways have been used from start to finish, but most languages have not been judged by people
who speak them. The times the app shows are estimates.

**[Download the app](https://github.com/Smit-TV/TinyVocaVoiceCreator/releases/latest)**

## Three ways to create a voice

1. **Clone your own voice.** Read 20 sentences aloud. The app checks the sound of each one, and Tiny Voca Fast can read
   the sentence to you first.
2. **Clone a voice from old recordings.** Choose voice messages, videos or other recordings. Kaggle finds the clear speech
   in them, and you decide which pieces to use. Nobody has to read anything, so it also works for people who cannot speak
   any more. About one minute of clear speech from one person is enough.
3. **Create a voice from a description.** For example: "a man, about 40 years old, a calm and soft voice". You get five
   test voices and choose the best one.

## Only with permission

Clone only your own voice, or the voice of a person who allowed you to. Do not use a cloned voice to deceive anyone or to
pretend to be someone else. If you share a voice, ask its owner about that too: allowing a clone is not the same as
allowing everybody to use it.

## What you need

* A phone or tablet with Android 8.0 or newer.
* [Tiny Voca Fast](https://github.com/Smit-TV/TinyVocaAndroid/releases/latest), to use the finished voice.
* A free Kaggle account with a confirmed phone number, and its token. The [Kaggle guide](docs/kaggle.md) explains each step.
* A quiet room, if you record yourself. With a screen reader, use headphones, so that it is not heard in the recordings.

## From the first sentence to the finished voice

1. In **Settings**, press **Kaggle token** and save your token.
2. In **Voices**, press **Create a voice**, choose one of the three ways, a name and a language.
3. Record the sentences, choose the old recordings, or write the description.
4. Have test sentences or test voices made, and listen to them. This takes about 10 minutes, or longer when Kaggle is
   busy. If you do not like the result, try again: it costs little.
5. Press **Make the long recordings**. Kaggle reads hours of sentences in the new voice. 5 hours of speech take about an hour.
6. Press **Train the voice**. With the usual settings it takes about 3 to 5 hours for Russian, 2 to 5 hours for Hindi,
   Korean and Vietnamese, and 1 to 2 hours for the other languages. You can hear test sentences every 3,000 steps while it runs.
7. Press **Save the voice for Tiny Voca Fast**. If an earlier step sounded better, you can save that one instead.
8. In Tiny Voca Fast, press **More options**, then **Import a voice**, and choose the file.

You can close the app while Kaggle works and come back later. You choose the hours of speech and the number of training
steps yourself: more of both can make a better voice, but uses more of your weekly GPU hours.

## Languages

**Full voices, 22 languages:** Arabic, Chinese, Danish, Dutch, English, Finnish, French, German, Greek, Hebrew, Hindi,
Indonesian, Italian, Japanese, Korean, Polish, Portuguese (Brazil), Russian, Spanish, Swahili, Turkish, Vietnamese.

* Hindi, Korean and Vietnamese begin from a Finnish model, so they need more steps and may sound less clear.
* Hebrew has only about one hour of sentences.

**Test sentences only, 8 languages:** Burmese, Khmer, Lao, Malay, Norwegian, Swedish, Tagalog, Thai. Tiny Voca Fast cannot
use a voice trained by this app in these languages yet.

**The app itself** is translated into 39 languages besides English and follows the language of the phone. On Android 13 and newer you
can also choose another one for this app alone in the phone's settings. The translations were not checked by native speakers;
corrections are welcome in the issues here. Messages from the scripts on Kaggle are in English.

## Privacy

* The app sends your recordings and descriptions only to your own Kaggle account. The datasets and scripts it creates there are private.
* Your token is stored encrypted on the phone and is sent only to Kaggle.
* Logs are shared only when you press the button. The app's own logs, in Settings, never contain the token, recordings or descriptions.
  The logs on the Kaggle page come from Kaggle and can contain your voice description, translated into English.
* Deleting a voice in the app does not delete what was sent to Kaggle. Delete that on kaggle.com, under Your Work.

## If something goes wrong

* **The script has no internet:** confirm your phone number on Kaggle, see the [guide](docs/kaggle.md).
* **It waits for a long time:** Kaggle is busy. You can close the app and come back later.
* **Something failed:** open the **Kaggle** page, then the logs of that voice, and copy or share them. Read them before you
  post them in public.

Questions and news: [Telegram channel](https://t.me/smit_tv_official) (in Russian).

## Built with

* [VoxCPM2](https://huggingface.co/openbmb/VoxCPM2) (Apache-2.0) clones and designs the voices.
* [tiny-voca](https://github.com/n4ze3m/tiny-voca) and [tiny-voca-ru](https://github.com/yilbegan/tiny-voca-ru) (Apache-2.0) train them.
* [Whisper](https://huggingface.co/openai/whisper-large-v3-turbo) and [Silero VAD](https://github.com/snakers4/silero-vad) (MIT)
  check and cut the speech, and [wav2vec2](https://huggingface.co/facebook/wav2vec2-lv-60-espeak-cv-ft) (Apache-2.0) finds where each sound begins.
* [Qwen3-4B](https://huggingface.co/Qwen/Qwen3-4B) (Apache-2.0) translates the descriptions.
* Sentences: [FLEURS](https://huggingface.co/datasets/google/fleurs) by Google (CC BY 4.0, a few corrected) and
  [Mozilla Common Voice](https://github.com/common-voice/common-voice) (CC0).

A training begins from a published Tiny Voca model, and its license matters if you share the voice. Most are Apache-2.0;
Greek and Portuguese are CC BY 4.0, and Swahili is CC BY-SA 4.0. The saved file names the model and its license.

## Building

With JDK 17 or newer and the Android SDK 36: `./gradlew assembleRelease`. Without your own signing key in `local.properties`
(`release.store`, `release.alias`, `release.password`) the app is signed with the debug key.

## License

The code of this app is under the [Apache License 2.0](LICENSE). The sentences, models and libraries keep their own licenses.
