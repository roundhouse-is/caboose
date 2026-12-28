---
type: Guide
title: Pay a bill
description: Scan or share a bill, check one card, and open your bank app with the transfer filled in.
status: stable
tags: [bills, payments, scan, share]
---

# Pay a bill

This page is about the Android app. For the iPhone, see [Pay a bill on iPhone](bills-on-iphone.md).

Scan a bill, check one card, tap once, and your bank app shows the transfer filled in. **Caboose never pays.** It has no access to your account and does not know whether you paid unless you say so.

## Ways in

| Way | What happens |
|---|---|
| Plus menu, **Scan a bill or letter** | Scan pages with Google's document scanner (falling back to the plain camera when off or unavailable), pick photos of one bill, or pick a PDF. If it turns out to be [a letter](what-a-letter-wants.md), its card says what it wants |
| Share a picture or a PDF with Caboose | If it holds a payment code, the card appears by itself and nothing is sent. Any other file is attached to a message, and **Read it as a bill or letter** makes the card |
| A bill in a chat, as a photo, a PDF or pasted text | Say that you want to pay it. The card appears under the answer |

A bill with a payment code needs no server. A bill with only words is read on the phone too. Your server is asked only when the payee, the amount or the reference was not found, and it gets the words, never the picture. **What else does it say?** on the card reads the paper as a letter. That needs your server.

The currency is the one on the paper. When it is not clear, the card shows the amount without one and asks. A paper that says it was paid, such as a receipt, is no bill to pay. A reminder, or a bill that only names an earlier payment, still is one.

A space in a sum can stand between thousands or part a quantity from a price. When the bill does not settle it, the card shows both sums and you pick one.

A bill without an account for a bank transfer, such as many in pounds or dollars, needs only the payee and the amount. The card can remind you of it, and **I paid it** closes it. There is no code for it.

## The card

| Word beside a line | Meaning |
|---|---|
| **Read from the QR code** | It stands in the payment code of the bill |
| **Number checks out** | The check digits of the number are right, including the Inland Revenue sum of a New Zealand account. That finds a misread digit. It does not say whose account it is |
| **Adds up** | The lines of the bill add up to the amount, or it stands there twice |
| **Compare**, amber | Only you can confirm it. The same line of your bill is shown under it. On a BPAY bill the reference says **Compare with the bill**: no public check exists for it |
| **You typed it** | You changed it. Tap any line to change it |

**They match** confirms the amber lines. Then **Open in my bank app** appears.

The first time a bill comes from a payee and account that are not kept yet, the card asks once: "Keep Musterstrom and this account for next time?" **Keep** saves them for next time. **Not now** keeps nothing and does not ask again on this bill. The next bill from that payee asks again.

| The card says | What to do |
|---|---|
| The code and the print do not match | Look at the bill, or call the sender on a number you already have. Nothing opens until you pick one |
| New account. Last time it ended in ... | Call the sender before you pay. Changed accounts are a common fraud. This compares only with payees you kept |
| The account number was not read correctly | Type it from the bill. Caboose does not guess a digit |
| This page has two payments | Pick one |
| The money is collected by itself | You may not need to pay. **Show the details** goes on anyway |
| You marked this bill as paid on ... | It may be the same bill again |

## Your bank app

The first time, pick your bank app from the list. Settings, **Bank app** changes it. What a bank app accepts differs, so Caboose tries one way and remembers which one worked:

| Way | When |
|---|---|
| A payment link | Your bank app takes such links, or the bill has a public one |
| The payment picture, as a picture or a PDF | Your bank app takes files from other apps. The picture holds the code and the same details in print |
| The saved picture | Your bank app takes neither. The button says **Save the code and open** and the app's name, and the steps are on the card: "Start a transfer in your bank app.", "Tap its scan icon.", "Pick the code from your photos." Caboose saves the picture to your photos and opens the bank app. A bank app that opens without the transfer filled in after a link gets the same: you tap **It did not work**, and Caboose goes on to the saved picture by itself |
| **Copy details** | Always there. Copies all fields in the order the bank app asks, and opens a sheet with **Copy** for each field |
| **Show the code** | For the camera of a second device. A camera cannot scan the screen it is on |

Caboose remembers per app which way worked, so the next bill goes there first. Check the transfer in the bank app. Only you can send it. Your bank compares the name with the account: stop if it warns you.

New Zealand and Australian bills have no code or link to hand over, so their card has no **Open in my bank app**. It shows the fields to copy in the order the bank app asks:

| Country | Order of the fields |
|---|---|
| New Zealand | Payee, account, amount, Particulars, Code, Reference. Each of the last three has at most 12 characters |
| Australia, BPAY | Biller code, reference (CRN), amount. The reference is marked **Compare with the bill** |

**Copy details** copies all of them in that order. Each field on the card has its own **Copy** at the end of its row, under the value at the largest text, and shows **Copied** for 2 seconds. The copied amount is the plain number, such as `184.50`. The sheet of **Copy details** also has a **Copy** for each field.

An Indian bill with a UPI code shows the payee name and amount from the code to compare with the bill. On Android, opening it asks which UPI app and hands the code over unchanged. Caboose never makes a UPI link from a UPI ID printed on a bill.

When the amount changes, by confirmation or by typing, the old code and link are dropped and a new code is made from the card, so the old sum is never handed over. A new read of the bill from its card keeps the confirmed amount and an unmatched compare mark.

## Afterwards

Back in Caboose the card asks one thing: **Did you pay it?** **Paid** files the bill in the chat and deletes the saved picture from your photos. It also tells Caboose that this way works for your bank app. **Not yet** offers a [reminder](timetable.md#reminders) two days before the date on the bill, at 9:00. It says who the bill is to, the sum and the day, and "Reminder" while the phone is locked. A medical bill is not named.

A bill that is also in [Your bills](folders.md#your-bills) is paid in both places, wherever you say it, and **Undo** or **Not paid after all** opens it in both. When a receipt settled it in Your bills, only the card is open again. The notice of the reminder has **I paid it** and **Later**.

**It did not work** is for a bank app that opened without the details or did not read the code. Caboose notes that for this bank app and shows the other ways under "Use one of these instead." When there is a way that did not fail, the card also says "Caboose will try another way first next time."

**Keep in a folder** on the card puts the bill into one of your [folders](folders.md#papers), with its file.

## What Caboose remembers

Only payees and accounts you chose to **Keep** stay on the phone, so that a changed account can be noticed. They are in **About me**, **Payees from your bills**, where a tap opens each one, with **Take it out**. Payees stored by an earlier version stay kept. They are in a [backup](backup-and-restore.md) only when it is locked. Deleting the chat of a bill deletes what it said. A [temporary chat](temporary-chat.md) remembers nothing and offers no reminder.

## What it reads

| Reads | Does not read |
|---|---|
| The euro code (GiroCode), BezahlCode, Swiss QR bills, payme links, UPI codes | Codes of other kinds, PAY by square |
| Printed bills in German and English, New Zealand account numbers with Particulars, Code and Reference, Australian BPAY boxes | Handwriting |
| The Inland Revenue sum of a New Zealand account | A code made from a printed UPI ID |
