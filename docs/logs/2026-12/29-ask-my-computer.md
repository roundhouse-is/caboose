---
type: Log Entry
title: "Ask your computer, and it is done there"
description: "What a person asks for on their computer is done there, a call that was not clear says so, and a computer without a browser says which one it needs."
tags: [log, computer, android, ios]
kind: Feature
status: stable
---

- **A website that you ask for on your computer opens there**, whatever page it is. Before, the assistant took that way only for pages that need your sign-in there.
- **A plain address opens on the phone**, also without `https://` in front, such as `library.example`. Before, the page tool and the browser refused it.
- **One computer needs no name**: a wrong name in a call means the only computer. With several, the one that you named in your message is taken, also when the call left the name out. If you named none, it takes the one that can do it, shares the folder or answers your chats, and asks when a wrong name leaves that open.
- **A job that was not clear says what was not clear**, such as how far to turn the photos. It does not say any more that a file is missing. The assistant knows that it sees names, sizes and days and not what is in a file.
- **A computer without a browser that works says so**: "It works with Chrome, Edge, Brave or Chromium", on Linux with Firefox too. A card under the answer has the button **Show it on** and the name of the computer. The links then open there, where the browser has to be installed.
    - Only your tap asks for it. The assistant cannot, auto mode does not, and a call that got no answer is not sent again, because a window comes to the front at the computer.
    - The page **Websites** says which browsers work.
    - **A public page is read on the phone in the same step.** The first line says that it was read on the phone, not at the computer and not signed in. Not at a website that you signed in to at the computer, where the public page is not what you asked for. Where reading fails, or the page wants a sign-in, nothing is said to be read.
- **Two shared folders of one name ask which one**, such as two "Photos". Before, the first was taken without a word. The question shows both, each by its number of files and whether it is there now, and by two of its files where both hold the same number.
- **A password that was typed is no longer said to wait** after the page moved by itself, lost its password field, or a press went out. Before, the assistant could press or fill in again for nothing.

See [Your computer](../../design/your-computer.md).
