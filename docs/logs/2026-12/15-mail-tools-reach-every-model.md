---
type: Log Entry
title: "Mail and folders reach every model"
description: "A chat on a cloud model of a Roundhouse gets its tools, mail is asked about with a small tool set, a call written as text runs or is not shown, and a silent server or a model without tools is told."
tags: [log, fix, android, ios, tools, mail, folders]
kind: Fix
status: stable
---

A chat on a model that a Roundhouse reaches in a cloud, such as `deepseek`, got no tools at all: its list entry names a few parameters without `tools`, and the app read that as a no. Such a model could not search mail, and said that no mail tool was connected. Now only what the gateway states in its caps counts as a no, and a model it says nothing about gets tools until a request shows otherwise. Both apps read the list this way.

A chat that starts with a small set of tools, because the window is small or the model's tool support is not known, asks the decision model about the missing ones. Mail comes last in the registry and was never asked about. Each group now takes its turn, and a mail search brings mail read and the folders with it.

When a model writes a tool call as text, the text is not the answer. A call that names a tool of the chat runs, with the same approvals, and a close name such as `search_emails` is read by the decision model. Otherwise the model is told once that nothing ran.

The mail search says that it returns the newest ten first, and how to ask for a span of time and for older mail.

When the server sends nothing for 90 seconds, "Nothing from the server for 1 min 30 s" stands under the working line, with Try again beside Stop. The request goes on, since a long prompt can take that long, and the line goes when the next byte comes. When the list of the server says that the chat model takes no tools, or a request was refused for them, a line above the text box says that mail, folders and the phone are off.

The steps under an answer no longer show the notice, meant for the model, that a mail asks the assistant to act. In its place stands a line with an amber dot: "A mail here tells the assistant what to do. Caboose treated it as text only." Both phones keep reasoning that a server streams as `reasoning_content` with its turn and send it back as it came, since DeepSeek refuses a request with tools without it. All of this is on both phones.

[Model routing](../../architecture/model-routing.md#tool-support) and [the context engine](../../architecture/context-engine.md#which-tools-a-chat-carries) say how it works.
