---
type: Guide
title: Model servers
description: Use one server for everything, or give chats, images, speech or decisions a server of their own, and what happens when a server is away.
status: stable
tags: [models, setup, settings]
---

# Model servers

One server does everything: an address, a key if it needs one, and a model for each job. Any server with OpenAI-compatible paths will do. Settings, **Models** holds all of it.

Any single job can have a server of its own. The others stay where they are.

| Job | Used for |
|---|---|
| Chat model | All chats, also open ones |
| Image model | **Make a picture** and the draw tool |
| Speech to text | The microphone and what you say in Live |
| Text to speech | Read aloud, clips and Live's voice |
| Second opinion | The model that [Ask another model](rich-chat.md#a-model-for-second-opinions) asks. Not set until you choose one |
| Decisions | Quick yes-or-no checks, like whether a mail fits a rule. Shown when a server lists a decision model or you have two servers |

Some image models only change a picture and cannot draw from words. Where the server says so, as OpenRouter does, they are not in the list for images, and Caboose uses them only to change a picture. If you chose one before, it stays, and the row says what it cannot do.

Tap a job to pick its model. With one server no server name appears anywhere. With two or more, a job that runs on another server than chats shows its name, and errors say which server they mean.

## Check what this model can do

Settings, Models, under the chat model row has **Check what this model can do**. The line above the button says that it sends a few small requests to your server for this model and costs a few tokens.

One tap sends a tool call it must make, a JSON answer and a photo when the list offers one. Each is a separate request, so an open chat's prompt and its cache stay as they were. The check never runs by itself. It shows plain results:

| Result | Means |
|---|---|
| `Uses tools: yes` | It called the probe tool through the tool interface |
| `Uses tools: yes, it writes calls as text` | It wrote the call in its answer, so its tools go [in words](../architecture/tool-calling.md#the-text-protocol) |
| `Uses tools: no, it refused the tool request` or `Uses tools: no, it did not call the tool` | Tools and the features that need them are hidden for this model until you check again |
| `Reads photos: yes` | It answered about the probe photo |
| `Reads photos: no, the server says it does not` | The list says it takes no photos, so no photo was sent |
| `Reads photos: no, it refused the photo` | It refused the probe photo, and pictures in chat are hidden for it |
| `Answers in JSON: yes` or `Answers in JSON: no` | It did or did not answer with the JSON asked for |

The measured result is kept with the server's list. What the check measured wins over what the list says and over a pool alias promise, and `app_status` and the self-help **Models** report explain from it. A later real chat that shows otherwise still wins.

## Give a job its own server

1. Settings, Models, tap the job, then **Server and path**. For second opinions it says **Another server**.
2. Pick a server from the list. `Same server` is the one that does every job without its own. A server that lists no model for the job cannot be picked.
3. If the server is not there yet, tap **Add a server for this**. The form is the one below and asks about this job only.

The job keeps its model name when the new server has it too, else it takes the usual one. For chats Caboose asks when there is more than one to pick from. Messages that wait in a chat go to the new server.

## A server with unusual paths

**Advanced** on the same page holds the path of that job on that server. It starts with the standard one:

| Job | Standard path |
|---|---|
| Chat model | `/v1/chat/completions` |
| Image model | `/v1/images/generations` to draw, `/v1/images/edits` to change an image |
| Speech to text | `/v1/audio/transcriptions` |
| Text to speech | `/v1/audio/speech` |
| Decisions | `/v1/systemone` |

Second opinions use the path of the chat model.

**Test and save** does the job once for real and keeps the path only if it works. The page says what the test costs, for example one picture. A path has no `?` or `#`, and a whole address is taken only when it starts with the address of the server. The test for changing an image sends no picture. Without that path a changed image is [drawn again](rich-chat.md#change-an-image) from a new description. **Use the standard path** goes back.

A server with no model list cannot be asked for its models, so there you type the name, and the path beside it.

## Add a server

1. Settings, Models, **Add another server**, or **Add a server for this** on a job's page.
2. Type the address, and a key if it needs one. **Check** looks at the server and saves nothing. A final `/v1` is dropped. Without `http://` or `https://` the app tries `https` and then offers **Use http instead**.
3. Read what the server lists, give it a name and tick the jobs it should do. A job that nothing does yet is ticked already. Each row says who does it now.
4. **Add**.

| The server | What you do |
|---|---|
| Says what each model does | Tick jobs |
| Gives only names | Pick a model for each job you want. Caboose does not guess from a name |
| Has no model list | Type the model names, and a path if it is not the standard one |

A chat model you typed gets "OK", and a decision model that the list does not mark as one gets one fixed question. Neither holds text of yours. The name is kept only if the answer has the right form.

A service has no address to type. The form names OpenRouter and the plans first, with the pages below.

## First server

Setup asks whether you have an AI server, which is what runs the models that answer you. The first screen shows three ways and puts the rest under **Other ways**. The welcome also offers **I used Caboose before** on both apps, so a backup comes back before setup asks for a server.

| Choice | What you do |
|---|---|
| **No, or I am not sure** | This leads to OpenRouter, a service on the internet. Read what it costs and who gets your messages, pick where it stops ($5, $10 or $25), agree on their page, and you are back. On iPhone, **I have a key** takes one you made there yourself |
| **Yes, Roundhouse**, recommended | Paste the address and your key. Everyone who uses a Roundhouse has their own key. Address help and `rh keys mint` are behind **Where do I find these?** |
| **Yes, on my computer** | For Lemonade, Ollama, LM Studio and others. The page names the one setting that lets the phone in, and on iPhone warns about the local network question. Type the computer's address. Without a port, Caboose asks the usual ones |
| Under **Other ways**: **Continue with ChatGPT** | Use your own ChatGPT plan, see [below](#your-chatgpt-plan) |
| Under **Other ways**: **I have an AI plan already** | Mammouth, OpenCode Go, Mistral, Gemini or Ollama Cloud. Make a key on their page, come back and tap **Paste key** |
| Under **Other ways**: **Type an address** | Any other server that speaks like OpenAI: the address, and a key if it needs one. Caboose finds the model list with or without `/v1` in the address, reads what each model can do, and names the server after its address. You can add as many as you like. Base URL wording is behind **Where do I find these?** |
| Under **Other ways**: **See an example** | A short chat with fixed words and an approval to try. Nothing is sent, done or saved |

Connected goes straight to the chat. One green line at the top says **Connected to Roundhouse. What works** (with the server's name there, or its address when it has no name); **What works** opens the old Ready list as a sheet, and the line goes once the first answer is in. The same list is in Settings, **What works**. A job the service has nothing for is not offered. When the list gives names but not what each model does, Caboose sends one word to each model and keeps the first that chats; that choice is in **What works** and can be changed in Settings, **Models**. When there is no model list, type a name and tap **Test with a short message**, which sends "OK".

### Your ChatGPT plan

OpenAI lets open source apps use the ChatGPT plan you have, and names Plus and Pro for it. **The free plan does not work**, and the page says so before your browser opens. **Choose another way** leads back to the other servers. Caboose has no account, no server and no fee in between.

1. Tap **Continue with ChatGPT**, on the first page or in Settings, Models, **Add another server** (on iPhone **Add a server**).
2. Read what it uses and who gets your messages, then tap **Continue with ChatGPT** again.
3. Sign in and agree in your browser, or on iPhone in the sign-in sheet. The app comes back by itself.

| Part | With the plan |
|---|---|
| Chats, tools, skills, research, the Timetable | Work |
| Photos | Sent. If the model takes none, Caboose says so |
| Pictures and voice | Not in the plan. OpenAI does not let other apps use its voice with it. The microphone and Live ask [how Caboose should listen](voice.md#who-listens). Settings, Models has **Add pictures and voice**, which adds another server for them. What the [phone speaks and hears by itself](voice.md#who-speaks) works without one |
| Models | Those that ChatGPT lists for your account, in its order. The first is used until you choose |

Above the message box it says **Using ChatGPT plan**. **Manage usage** opens your ChatGPT settings, where you see what Caboose used and can limit it.

**Sign out** on the page of the server ends the sign-in at ChatGPT too. If ChatGPT does not confirm that, Caboose says so, and you can disconnect it in your ChatGPT settings. **Use another account** replaces the one in use. For two accounts at once, add the plan a second time.

If Android closes Caboose while your browser is open, the page cannot come back. Open Caboose, tap **Open the page again** and agree once more. On iPhone the sheet stays over Caboose. If you close it, or iOS ends Caboose meanwhile, the sign-in starts again from the page of the plan.

### What a service costs

Caboose takes nothing. Your account pays, and one message can take several requests. The line under an answer shows the cost when the service reports it, and nothing when it does not.

- **OpenRouter** starts with a model it picks for each message. The limit you chose is a limit of Caboose's key there.
- **Mammouth** plans include a small credit for other apps, apart from the Mammouth app, and a limit for every three hours. Chat and pictures are offered: its list states which models draw, and the image endpoint works. Speech is not offered, since those endpoints answer 404.
- **OpenCode Go** is a monthly plan with a limit for every five hours, week and month. Make a personal key in the OpenCode Console, under Account, in the workspace that has Go; a key without Go is refused with **This key has no OpenCode Go plan**. Your messages go to OpenCode and on to the company that runs the model, in Europe or the US, and are kept from 0 to 55 days depending on the model. Go has no models for pictures or voice, so only chat is offered. Models that Go serves only in a format Caboose does not speak are not listed. A free model that Go keeps for its own app says so the first time and is then not offered.

### When a service says no

| The card | Means |
|---|---|
| **Caboose reached its limit** | The limit of Caboose's key. The account may still have credit. Raise it on the website |
| **No credit left** | The account is empty |
| **A limit is reached** | A plan takes no more for now. The card quotes what the service said |
| **Signed out** | The key is gone there, or the sign-in ended. Tap **Sign in again**, **Paste a new key** or **Continue with ChatGPT** |
| **ChatGPT usage limit reached** | The limit of your plan, or the one you set for Caboose there. **Manage usage** shows which |
| **Not signed in**, after ChatGPT | The reason can be the plan. The card shows the code that OpenAI gave, which helps when you report it |
| **This ChatGPT account cannot be used here** | OpenAI does not allow this plan or workspace in other apps |
| **Your ChatGPT plan is not in use yet** | You signed in and did not allow the plan. **Continue with ChatGPT** asks again |
| **ChatGPT cannot answer now** | It was tried three times. You are still signed in |
| **ChatGPT said no** | The card quotes the reason. Trying again rarely helps |

Your message is kept. **Try again** sends it once more, and **Use another server** lets you pick a chat model of another one. Links to change a limit or add credit are in the `full` build. The `play` build says where to go. **Manage usage** is in both.

## Change, remove, sign out

| Action | Result |
|---|---|
| New name | Saved without a check. Chats are not touched |
| New address or key | Checked first. If the check fails, the old one stays. A saved key is never shown again |
| **Remove this server** | The sheet names the new place of each job and lets you change it. The key is deleted |
| **Sign out**, with one server | Deletes the key and goes back to setup. Chats and About me stay |
| **Sign in again**, or **Use another key**, for a service | Replaces the key. Jobs and models stay. The old key works at the service until you delete it there |

When the server that does every job without its own goes, the next one in the list takes that place. A server cannot be removed while chats run on it and no other one lists a chat model.

## When a server is away

Only what needs that server waits. Its buttons are dimmed and say `Studio is not answering.`, its row in Settings says `Not answering. Images need it.`, and the rest goes on. Live needs a server that hears and one that answers, and one that speaks when the [phone has no voice](voice.md#who-speaks). It names the server that is missing. The app looks again every 15 seconds while a chat, the Models list or a server is open, and never sends a request to another server instead.

Model lists are kept on the phone, so what the app offers does not change when a server goes away or the app starts without a network.

## When a model is gone

| Job | What happens |
|---|---|
| Images, speech, decisions | The first model of that kind on the same server does it, and Settings says so: `local-draw is not listed. Using image for now.` Your choice is kept for when it comes back |
| Chats | Nothing is changed for you. Chats say `Your server does not list local-large.` with a way to Settings |

That is about a model you chose. While you chose none, a server with one chat model uses it. With several, chats say `Choose a chat model for your server.`, and **Choose** opens the list. Nothing is sent until you did.

There is no model per chat. [Ask another model](rich-chat.md#ask-another-model), Research, Live and the Timetable may use another model for their own work.

## On iPhone

It works in the same way, with these differences:

| Part | On iPhone |
|---|---|
| Add one | Settings, **Add a server**. The page asks for the name and, under **Use it for**, for the jobs. A job that nobody does yet is ticked already |
| Give a job its own server | Tap the job and pick one under **Server**, above the list of models. **Add a server for this** asks about this job only |
| A server | Tap it in Settings for its name, address, key, jobs and **Remove this server**. With one server that page is not there, and Settings shows it as before |
| Decisions, and finding by meaning | Always on the server that chats run on, because both read the words of chats. There is no row for them |
| Listening and speaking | Who steps in is under [Who speaks](voice.md#who-speaks) and [Who listens](voice.md#who-listens). Live needs the servers with those jobs only where the iPhone does not do it |
| When a server is away | Only what needs it waits. When chats run on your own computer, Caboose can [ask another server](own-computer.md#when-the-computer-is-asleep-or-off) after your yes |
| Unusual paths | A server without `/v1` is found by itself. Other paths that differ work from Android |
