---
type: Log Entry
title: "An answer to a letter has its day"
description: "The draft has the date, no guessed Mr or Ms, and no gap for a phone number that nobody needs."
status: stable
kind: Fix
tags: [log, android, ios, letters]
---

# An answer to a letter has its day

**Write an answer** left "[Date]" and "[Your Phone Number]" to fill in, wrote "Dear Mr Sample" to an "A. Sample", and the model first looked for an attachment that is not there. The [request](../../architecture/letters.md) now gives the day and says all of that. When the name or address is not known, the letter ends with its closing words and has no "[Your Name]" below them. What the letter asks for and you did not say, such as a meter reading, stays a gap that you can see.

The card also said "the signed form Form 7B". A word right before the name that begins with it is left out.
