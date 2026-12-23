---
type: Guide
title: Voice
description: "Who reads your answers aloud and who writes down what you say, your server or the phone, in which voice and how fast."
status: stable
tags: [usage, voice, settings]
---

# Voice

Your server reads answers aloud when it has a voice. When it has none, the phone does it with a voice of its own, so **Read aloud** works on every server. Settings has a **Voice** section when your server or the phone itself can speak or listen, and as long as the list of models has not loaded. The speed and the voices are there when one of them can speak. What the phone has loaded for listening can be deleted there with every server.

## Who speaks

| Who can speak | What Settings shows |
|---|---|
| Only the phone | **This phone**, and that your server has no voice |
| Only the server | **Your server** |
| Both | A choice. Your server speaks until you pick **This phone** |

- The phone uses only voices that work without a connection, so what it reads does not leave the phone.
- When the server's voice fails in the middle of an answer, the phone reads the rest and a line says so. The next answer asks the server again. While the server cannot be reached, the phone begins at once.
- An answer is read in its own language. When the phone has no voice for that language, the server reads it, or the app says which voice is missing. You add voices in the settings of Android, under text-to-speech.
- Clips are made by the server only. A page, a file or an answer that you ask to [hear](rich-chat.md#read-this-to-me) is read by whoever reads answers.

On iPhone it is the same, under **Voice** in Settings, with **This iPhone** for the phone. Its voices are those that are on it. More can be added in the Settings app of the iPhone, under **Accessibility**. An **Enhanced** or **Premium** one sounds more natural, and once it is there Caboose reads with it, unless you picked another.

## Who listens

Your server writes down what you say when it has a model for it. When the server cannot, the phone can do it after one download of 672 MB. Then Live works on a server that only chats, and on Android dictation too.

| What you do | What happens |
|---|---|
| Tap the microphone in a chat, or open Live, and nobody can listen yet | **How should Caboose listen?** opens with two ways. Nothing loads before you choose |
| Choose **With a voice service** | **Add a server** opens. Afterwards you are back in the chat or in Live |
| Choose **On this phone** | The download begins. On mobile data it asks first |
| Leave Caboose while it loads | It goes on, and where it stopped when the connection was gone. **Stop** ends it |
| Speak, once it is loaded | The words come after you stop speaking, not while you speak. Your voice stays on the phone, and only the words go to your server |
| Open **Voice** in Settings | **Who listens** shows who does it. When both can, you pick. There you also load it on a phone whose server listens, and **Delete** it |

- A service whose list has only names, such as OpenAI with a key of its own, does not say what its models do. Pick one for **Speech to text** and one for **Text to speech** when you add it. If it does not list its voices either, type the name of one in **Voice** in Settings.
- The phone understands 25 languages of Europe, German and English among them, and finds out by itself which one you speak. For other languages you need a server that listens.
- Parakeet needs a 64-bit ARM chip and 6 GB of memory. Where it cannot run, the phone's own speech recognition listens instead when the phone has one. **Who listens** and Live name it plainly: **Your phone's speech recognition (Google)** or **(Apple)**. Nothing is downloaded, and the sound may go to Google or Apple. Where the phone has no such recognizer either, **Voice** says why and that a server that can listen will do, and nothing is offered.
- That recognizer can hang. Each attempt is bounded by the length of the recording plus 10 seconds; when it does not answer, Caboose cancels it, says in one line that it did not hear and to try again, and Live stays open for the next turn.
- When a download fails, the reason says what to do, and the free-space fault says to free up space and try again. When the model cannot start after its files are here, **Delete download** is offered instead of another download that would fail the same way. After Delete, it can be downloaded again.
- When the server fails to hear a recording, a phone that has the download hears the same one. When you picked **This phone**, the server never gets your voice.
- The first words after a pause take a few seconds longer, because the model has to start. It leaves the memory when Live ends, a minute after dictation, and when memory is short.

On iPhone it is the same with these differences:

- Caboose has no microphone button in a chat, because the keyboard has one. So only Live asks **How should Caboose listen?**, with a voice service first and the download on this iPhone second. Once the download is here, it says **Listen on this iPhone**. Before the system microphone question, both apps show one plain sentence with **Not now** and **Allow**; Android's dictation in the text box does the same when you tap its mic.
- **Who listens** is a row of its own in Settings.
- It listens with the screen off too. The model leaves the memory when Live ends or when iOS says that memory is short, and the next words start it again.
- Parakeet needs an iPhone with 6 GB of memory. Where it cannot run, the iPhone's own speech recognition listens instead, with SpeechAnalyzer where available and SFSpeechRecognizer otherwise. It asks for speech recognition permission the first time it is needed, not at launch, and the sound may go to Apple.
- Closing Caboose does not end the download. iOS goes on with it, and Caboose checks it when you open it again.

## Voice and speed

The server has one voice for Read aloud, clips and Live. The phone has one for each language.

| What you do | What happens |
|---|---|
| Pick a speed | 0.8x, 1x, 1.25x or 1.5x, above the voices. The phone changes the speed and keeps the pitch, so it works with every server. Clips play at normal speed. On iPhone it is the row **Speed**. |
| Tap a voice | Caboose uses it from now on and plays one sentence in it. Tap it again to stop. Only one plays at a time, and leaving the screen stops it. |
| Pick a language | Shown when the phone speaks and has several. First come the languages the phone is set to, and a button opens the rest. Android gives its voices codes and no names, so they are counted: German 1, German 2. On iPhone they have names. |
| Type a name | Shown when the server speaks and does not list its voices. The name is kept only after the server has spoken in it. |

A list of more than 12 voices starts with the voice in use and the ones that speak the language of the phone. A button opens the rest, and a search field finds a voice by its name or language.

Many servers name a voice with a code, such as `multi_female_skye_v3_uranus_bigtts`. Caboose shows the part that is a name, here Skye, and adds a word when two voices would read the same. Where that is not enough, the code stays. The server always gets the code. A language or gender is shown under a voice only when the server or its code names one.

On iPhone, **Read answers aloud** in the **+** menu reads every answer when it is there. While it is on, **Aloud on** stands above the text box, and a tap turns it off and stops the voice. An answer that you stop is not read.

## When a voice is missing

Servers have different voices. When the speech server changes, a backup is restored or the app starts for the first time, a voice that the server does not list is replaced by the first one it lists in the language of the phone, or by the first of all. When the list could not be read, the voice stays. If the server then refuses it, the app reads the list again and goes on with a voice that is there. If there is still no list, it says that the server does not have this voice.

On iPhone **Voice** in Settings has the names that the server lists. A server that lists none is sent no name and speaks with its own voice. When it refuses that, the app says that it wants the name of a voice, and **Voice** in Settings takes one.
