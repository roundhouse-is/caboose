---
type: Design
title: Plain words
description: Every screen read as someone who has never heard of a token, a context window, OAuth or an endpoint. What is there, what a person can do with it, and what became of it.
status: stable
tags: [design, ux, words]
---

# Plain words

Caboose decides what it can know by itself. It asks a person only about what the app cannot know: money, where private text goes, and permission. Everything else on a screen has to be something a person can do something with.

## Rules

| Rule | Instead of |
|---|---|
| Say what happens, not how it works | "Runs still fire in Doze", "The skill is already loaded" |
| The assistant is Caboose, where the answers come from is the server | the agent, the gateway, the endpoint |
| Count in things a person can see: pages, pictures, times a tool was used | tokens, frames, steps |
| A fault says what went wrong and what to do now | the text of an exception, a page of HTML, JSON |
| When the app can try again by itself, it does that before it says anything | a button to try again as the first answer |
| A figure without a decision behind it goes to About | a line above the text box |

The words of an exception reach a screen only when it carries the mark `Told` (`net/Told.kt`), which says that its message was written for a person. For every other fault the screen brings its own line. The model still gets the full text of a tool that failed, and `RhException.said` keeps what the server sent.

## Verdicts

Keep: it earns its place. Reword: same function, other words. Itself: the app does or picks it without asking. Moved: still there, out of the way. Owner: it would take something away or change a default, so it waits for a decision, see [for the owner](#for-the-owner).

### Chat

| What is there | What a person can do with it | Verdict |
|---|---|---|
| Answer, copy, read aloud, more | Use the answer | Keep |
| Cost under an answer | See what was spent | Keep |
| Model name under an answer | Tell two answers apart | Only when it was not the usual model. Else moved to **Who wrote this** |
| "asked for auto" after the model name | Nothing | Moved to **Who wrote this** in the menu of the answer |
| "Context ~34k / 64k" above the text box | Nothing. Long chats are summed up by themselves | Moved to About |
| "Earlier messages summarized" | Know why an old detail is missing | Keep |
| Text, Image, Audio, Search, Phone, Research | Say what kind of answer is wanted | Owner |
| Number of pictures | Get more than one | Owner |
| Auto mode | Let Caboose act without asking | Keep, it is permission |
| Think harder | A better answer for more money | Gone: no server says which model is better. **Ask another model** asks the one you set |
| Ask another model | A second opinion | Reword: pages to read again, and only when there are many |
| Edit prompt, on a picture | Change what is drawn | Reword: **Edit the description** |
| Steps of an answer, in the side panel | See what was sent and what came back | Reword: answer, sent, came back, needs your OK |
| A tool that failed | Know that it did not work | Reword: a plain line, never a class name |
| Research card | Change the questions, start, stop | Start is in view, the rest is behind **Change**. Its tags are plan ready, waiting, failed |

### Live

| What is there | What a person can do with it | Verdict |
|---|---|---|
| On air, listening, muted | Know when to speak | Keep |
| Look, and a picture each time you speak | Show something | Reword: picture, not frame |
| Name of the model at the top | Nothing | Keep, it is where the voice of an answer comes from. TalkBack says "Answered by" |
| `[Looked at 1 frame]` in the saved chat | Remember that a picture went along | Reword on the screen. What is stored stays, so that old chats reach the model unchanged |

### Timetable

| What is there | What a person can do with it | Verdict |
|---|---|---|
| "Tell Caboose what to do" | Make a run in one sentence | Keep. An answer that cannot be read is asked for again, then the form opens with the words filled in |
| Queued, ready, fault | See what is next and what failed | Reword: next, on, failed |
| Route, prompt, trigger | Check the run | Reword: run, what to do, when |
| Dry run | See what a run would do | Reword: **Preview**. Owner for taking it out |
| Exact time and the permission for it | Get runs at the exact minute | Reword: no Doze, no scheduler |
| Tools of a run | Limit what it may do | Keep, it is permission |

### Tools and connections

| What is there | What a person can do with it | Verdict |
|---|---|---|
| Runs by itself, asks first or off, for each tool | Permission | Keep. One level for a group, single tools behind **More** |
| Text that describes a tool to the model | Nothing, but it is honest | Keep, under the details of the tool |
| Add a service: address, name | Connect notes, calendar and others | Keep. It is a service, because "server" means only the one that answers |
| Header and key | Use a service that gave a key | Reword: **It needs a key**. The header name has one line that says when to leave it empty |
| Client id and secret | Sign in where Caboose is not known | Reword: whom to ask for it. Only such a service shows it |
| Why a sign-in failed | Know whether to try again, or whom to tell | Reword: no metadata, no endpoints |
| Partial, fault | See that a server does not work | Reword: not well, failed |
| Refresh tools | Get tools that a server added | Reword: **Look for new tools** |
| Web search: service, key, address | Use a paid search | Keep. The key is called a key |

### Settings

| What is there | What a person can do with it | Verdict |
|---|---|---|
| Models: server and model for each job | Choose where private text goes | Keep. See [model servers](providers.md) |
| Voice: speed, then voices | Hear and pick a voice | Itself: voices for the language of the phone come first, the list is short, and the search field is there only for a long one |
| Names of voices, `multi_female_skye_v3_uranus_bigtts` | Tell them apart | Reword: Skye. Two voices never get the same name, and the server gets the real one |
| Your instructions | Say how Caboose should talk | Keep |
| Skills: steps, when to use, try it | Teach a way of doing something | Reword: no tokens, no score, no trigger, no bytes |
| Skills: test run | See whether it works | Reword: says how often tools were used |
| Skills: after how many uses to check | Nothing that a person could judge | Owner |
| Skills: versions | Go back to an older one | Keep |
| Python | Let Caboose calculate | Reword: says what it is for. The chat offers the download when it needs it |
| Backup: folder or Drive, password | Keep the chats safe | Reword: **Lock the backup**. Timetable instead of automations |
| Backup: how often, Wi-Fi only | Nothing once it works | Itself: every week, once there is a place. The choices are behind **More** |
| About: what the server offers | Understand why something is missing | Reword: you can use, not here |
| About: the last answer, in figures | Look into speed and cost | Keep. It is the only place that counts in tokens |

### Messages, calls, browser and screen

| What is there | What a person can do with it | Verdict |
|---|---|---|
| Who gets a draft or an answer, and when | Permission | Keep |
| "needs a server with a decision model" | Know why every draft waits | Reword: a model for quick decisions, and where to pick it |
| Daily limit and time to undo | Limit what is sent | Owner |
| Steps before screen control is on | Know what it sees and where that goes | Reword: your server |
| Sites the browser may open | Permission | Keep |

### Outside the app

| What is there | What a person can do with it | Verdict |
|---|---|---|
| Widget: fault, automations are off | See the next run | Reword: failed, the timetable is paused |
| Notices: an answer is ready, a run failed | Open it | Keep. The reason is a plain line |

## For the owner

Nothing here is done. Each one takes something away or changes a default. The most useful come first.

| | What would change | Recommendation |
|---|---|---|
| 6 | **Suggest improvements** loses its number of uses and is on or off | Yes. The app knows better when it has seen enough |
| 7 | **Preview** of a run goes. **Run now** shows the real thing | Yes, after a look at how often it is used |
| 8 | The number of pictures goes. "Draw three" does the same since [the row of modes is gone](no-modes.md) | Yes, after a look at how often it is used |
| 10 | Daily limit and time to undo for automatic replies get fixed values behind **More** | Keep the limit in view, it guards what is sent. Move the time |
