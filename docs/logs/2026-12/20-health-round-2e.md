---
type: Log Entry
title: "Health round 2e: booking, I booked and the doctors tool"
description: "Book on a doctor card opens the practice's own way with fixed words, I booked adds the appointment and the doctor, and the doctors tool plans a search from a chat."
tags: [log, health, folder, android, ios]
kind: Feature
status: stable
---

[Your health](../../design/health-folder.md#round-2e-booking) has round 2e on both phones. **Book** on a candidate card opens a sheet with the ways the card holds: online booking, a call with the practice's hours and open state, a mail draft that asks before sending, a web form, and 116117 in Germany with public insurance and a twelve-digit referral code. The words come from fixed templates in `health.json` by region and insurance, in the practice's language with the person's language under it; the reason on the referral stays out until **Add the reason from the referral** is tapped, and no folder medicines, diagnoses or results go in. **I booked** asks for the day and time, adds an appointment with the evening-before reminder and puts the doctor in **People**. The `doctors` tool joins a chat only once a health folder exists and the server has web search, and then stays; it shows a plan card with **Start**, runs the same research as Find a doctor and shows cards with **Keep** and **Book**. The tool text and booking vectors are shared in `health.json`; screenshots are in `health-shots/2e/`.
