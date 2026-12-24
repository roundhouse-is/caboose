---
type: Log Entry
title: "Keys that do not open are kept"
description: "A key store that does not answer costs nobody a key, a sign-in or a kept message, and a wrongly copied key is refused in its field instead of closing the app."
tags: [log, keys, backup, search, memory, android, ios]
kind: Fix
status: stable
---

- **A shut key store**: a secret that does not open now stays as it is, on both phones. Before, on Android one failed look and then any change of a setting erased the backup passphrase, the key for Nowledge Mem and the search keys, and a new message replaced the kept ones of Reply help. The pages say that nothing is lost, and the app looks again by itself. On Android a key that the key store does not take is reported on the page, and Clear this chat is offered only while the messages open. See [sealed secrets](../../architecture/storage.md#sealed-secrets).
- **Services in a chat**: a service whose key or sign-in does not open for one message is named in that message, and its tools are back with the next one. Before, its tools left the chat without a word. A service without a secret is used without asking the key store.
- **Backups**: none is made without its passphrase or without a key that belongs in it.
- **Copied keys**: spaces and invisible characters around a key are taken off. A key with a character that no request can carry is refused with one sentence in every field, and one that was stored before no longer closes the app. See [model servers](../../architecture/model-servers.md).
