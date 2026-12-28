---
type: Usage
title: Pay a bill on iPhone
description: Scan a bill, compare what was read, hand it to your bank app, say whether you paid, and be reminded or warned.
status: stable
tags: [usage, ios, bills, payments]
---

# Pay a bill on iPhone

Caboose reads a bill and fills in the transfer. You check and send it in your bank app. Caboose never pays, never signs in to a bank, and does not learn whether you paid unless you say so.

## Start

| Way | What happens |
|---|---|
| Plus menu, **Scan a bill or letter** | Take a photo, pick photos of it or pick a PDF. Caboose tells which one it is. Of a bill, one page with the payment code is enough |
| Share a photo or PDF with Caboose | When it holds a payment code, the card appears by itself and nothing is sent. For anything else tap **Read it as a bill or letter**, or write about it |
| Attach a bill to a message and say that you want to pay it | The card comes below the answer. This needs a chat model that can use tools |

When a bill says more than what to pay, such as a right to object, **What else does it say?** opens the card of [a letter](what-a-letter-wants.md).

It reads codes on German, Austrian, other euro, Swiss, Slovak and Indian UPI bills. A bill without a code works too: the iPhone reads its words, including New Zealand accounts and Australian BPAY boxes.

## The card

| On the card | Meaning |
|---|---|
| **Read from the QR code** | The payment code says so |
| **Number checks out** | The check sum of the account is right, including the Inland Revenue sum of a New Zealand account. It does not say whose account it is |
| **Adds up** | Net and tax give this amount |
| Amber, **Compare** | Nothing proves it. The place on your bill is shown beside it. Tap **They match** when you have compared. A BPAY reference says **Compare with the bill** because it has no public check |
| Red | Code and print say different things. Pick the one that is right, or ask the sender |

When something is missing, tap **Type the details**. An account number with a mistake in it is not taken. A bill that names no account for a bank transfer needs only the payee and the amount: leave the account empty, and the card can remind you of it and note that you paid.

A space in a sum can stand between thousands or part a quantity from a price. When the bill does not settle it, the card shows both sums and you pick one.

When a bill comes from a payee and account that are not kept yet, the card asks once: "Keep Musterstrom and this account for next time?" **Keep** saves them for next time. **Not now** keeps nothing and does not ask again on this bill. The next bill from that payee asks again.

## Hand it to the bank

**Open in my bank app** makes a picture with a payment code and opens the share list. Pick your bank app there. iOS does not let Caboose pick it, and not every bank app is in the list. Then tap **Save Image** and open the picture in your bank app. The card says what to do there: start a transfer, tap the scan icon and pick the code from your photos. A Slovak bill with a payment link opens the bank app directly.

New Zealand and Australian bills have no code to hand over, so their card offers no **Open in my bank app**. It shows the fields in the order the bank app asks, each with its own **Copy**:

| Country | Order of the fields |
|---|---|
| New Zealand | Payee, account, amount, Particulars, Code, Reference. Each of the last three has at most 12 characters |
| Australia, BPAY | Biller code, reference (CRN), amount. The reference is marked **Compare with the bill** |

**Copy details** copies all of them in that order and opens the sheet for copying one at a time. Each field on the card also has its own **Copy** at the end of its row, under the value at the largest text, and shows **Copied** for 2 seconds. The copied amount is the plain number, such as `184.50`.

An Indian bill with a UPI code shows the payee name and amount from the code to compare with the bill. iOS has no single link that opens UPI apps, so **Open in my bank app** shares the code picture with the app you pick. Caboose never makes a UPI link from a UPI ID printed on a bill.

When the amount changes, the stored code is dropped and the code and link are made from the card's amount, so the old sum is never handed over. **Try again** keeps a confirmed amount and its compare mark.

| Other way | For |
|---|---|
| **Copy details** | All fields in order, or one button for each line. New Zealand, BPAY and Swiss bills without a code need this |
| **Show the code** | The bank app on another phone |
| **Other ways** | Send the original bill, or save the picture to Photos |

## After that

**Did you pay it?** stands on the card until you answer. When the bank app opened without the details, **It did not work** shows the other ways. You pick the bank app in the share list each time, so Caboose keeps nothing about the way for the next bill. After **Not yet** Caboose offers a reminder two days before the bill is due, or in a week when it has no date. The reminder says who the bill is to, the sum and the day, and a locked iPhone does not show them. A medical bill is not named.

A bill that is also in [Your bills](folders.md#your-bills) is paid in both places, wherever you say it, and **Undo** or **Not paid after all** opens it in both. When a receipt settled it in Your bills, only the card is open again.

Caboose warns you when a kept payee has another account, and when you marked the same bill as paid. It keeps only the payees and accounts you chose to **Keep**. They are under **Payees from your bills** in **About me**, where a tap opens each one, with **Take it out**. Payees stored by an earlier version stay kept. A payee you said **Not now** to is asked about again on the next bill. Deleting a chat deletes its bills, reminders and payees.

A [temporary chat](temporary-chat.md) keeps no payees and sets no reminders.

## What leaves the iPhone

A bill with a code needs no server, and neither does one whose words say everything. Otherwise the words go to your server, which says whether it is a bill or a letter and what is missing. It never gets the picture. The list of payees is never sent. What you attach to a chat message goes to your server like any other attachment. How it works is in [Bills on iPhone](../architecture/bills-on-iphone.md).
