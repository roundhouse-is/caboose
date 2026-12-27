---
type: Reference
title: Report box contract
description: What a phone and our desk send to the box for reports and get back, the bytes of the seal, how long everything stays, and what the phone does on each fault.
status: draft
tags: [reports, server, contract, privacy, crypto, android, ios]
---

# Report box contract

The box takes a sealed report from a phone, keeps it until our desk has fetched it, and gives the phone our sealed answer. It cannot read either. It takes nothing else, and both apps work without it, see [ADR 0008](../adr/0008-a-report-box-is-the-only-server.md).

| Part | Where |
|---|---|
| The box, a Cloudflare Worker with a D1 database | `reports/box/` |
| The desk, a program for our computer | `reports/desk/` |
| Forms and sizes that both use | `reports/shared/protocol.ts` |
| Cases for both apps, with test keys | `android/app/src/test/resources/report-box.json` |

Neither app uses the box yet. No box runs, and nothing deploys one by itself.

## Words

| Name | What it is |
|---|---|
| `id` | The number of the report: 128 random bits as 32 characters of `0-9a-f`, made by the phone for each report |
| Short number | The first 8 characters of `id`. The phone shows it, and the person names it in a mail |
| `key` | The key of the report: made the same way. It stays on the phone and goes only into the `Authorization` header |
| `key_id` | The number of our public key that the report is sealed for: 1 to 2147483647 |
| `key_hash` | `hex(SHA-256("caboose-report-key-v1:" + id + ":" + key))`, 64 characters of `0-9a-f` |
| Times | Whole seconds since 1970, UTC |
| base64url | RFC 4648 section 5, without padding. The bits left over in the last character are zero |

## What a phone sends

Every answer is JSON. A fault is `{"error":"<name>"}`.

### Leave a report

`POST /v1/reports` with `Content-Type: application/json` and exactly these fields:

```json
{ "id": "<id>", "key_id": 1, "key_hash": "<key_hash>", "sealed_report": "<base64url>" }
```

`201` means the box has it now, `200` that it had it before. Both bring:

```json
{ "state": "waiting", "expires_at": 1800982000 }
```

The phone keeps the four fields as they are until one of these two answers came, and repeats them byte for byte. It seals once, not once for each try. It keeps the words of the report until the state is neither `waiting` nor `lost`, to be able to send them again.

### Ask

`GET /v1/reports/<id>` with `Authorization: Bearer <key>`:

```json
{ "state": "fixed", "expires_at": 1800982000, "sealed_answer": "<base64url>", "answered_at": 1798500000 }
```

`sealed_answer` and `answered_at` are `null` until we answer. A later answer takes the place of the one before.

### Take back

`DELETE /v1/reports/<id>` with `Authorization: Bearer <key>` gives `{"deleted":true}`. The box deletes the report, its state and its answer at once and tells our desk, which deletes its files at its next run. This works for 180 days after sending. Replies are reports of their own: the phone takes them back too, each with its own key.

When it is not known whether the report arrived, the phone first leaves it once more and then takes it back. Otherwise a copy that is still on its way could arrive after a `404`. A report taken back cannot be left again for 30 days. When the box answers `503 box_full` to that, the report is not there, and the phone forgets it.

### States

| State | Meaning |
|---|---|
| `waiting` | In the box |
| `received` | At our desk. The box has deleted the sealed report |
| `lost` | Our desk did not fetch it in 30 days, and the sealed report is deleted. See below |
| `read` | Read |
| `needs_info` | We need a word from the person. See below |
| `there_already` | Caboose can do it already |
| `planned` | Will be done |
| `wont_do` | Not going to be done |
| `fixed` | Repaired. The answer names the version |

**Lost.** The phone says "It did not reach us. Please send it again." On a tap it seals the words as a new report, with a new `id`, `key` and reply key. After a `201` it takes the lost one back, so that nothing stays twice should our desk have it after all.

**A reply.** The answer to `needs_info` is a new report in every respect, with one more field inside the seal: `reply_to`, the `id` of the first report. A second reply names the first report too, not the reply before. The box cannot see that they belong together. The phone shows them as one entry and asks for each. The answer with the latest `answered_at` counts. Our desk shows a report and its replies together.

### What the phone does on each fault

| Answer | Meaning | The phone |
|---|---|---|
| None, or anything that is not in this table, such as a page of Cloudflare | Offline, or the box is down | Keeps the report, tries again later and offers the mail |
| `503 unavailable` | A fault in the box | The same |
| `429 rate_limited` | Too many from this network in a minute. Others may share it | Waits `retry_after` seconds, which is 60 |
| `503 box_full` | 300 reports today, from everybody together | Keeps the report and offers the mail at once. Tries again after `retry_after` seconds and a random time of up to 6 hours, so that not all phones come at midnight UTC |
| `409 conflict` | The `id` is taken | Makes a new `id` and `key`, seals again and sends once more |
| `410 taken_back` | It was taken back | Forgets the report. Never sends it again |
| `404 not_found` on Ask and Take back | Wrong key, no such report, taken back, or older than 180 days. The box does not say which | Shows it as gone and stops asking |
| `400 invalid_request`, `413 payload_too_large`, `415 unsupported_media_type` | A fault in the app | Does not repeat it. Offers the mail |

## The seal

HPKE of RFC 9180, base mode, one message for each context:

| Part | Value | Number |
|---|---|---|
| KEM | DHKEM(X25519, HKDF-SHA256) | `0x0020` |
| KDF | HKDF-SHA256 | `0x0001` |
| AEAD | AES-256-GCM | `0x0002` |

```text
info   = "caboose-report-box-v1|info|" + purpose + "|" + key_id + "|" + id
aad    = "caboose-report-box-v1|aad|" + purpose + "|" + key_id + "|" + id
sealed = base64url(enc + ciphertext)
```

- `purpose` is `report` or `answer`. `key_id` is written in decimal without zeros in front. All are ASCII bytes, without a zero byte or a new line at the end.
- `enc` is 32 bytes. The ciphertext ends with its tag of 16 bytes.
- For an answer, `key_id` and `id` are those of the report, although it is sealed for the phone's own key.

| | iPhone | Android |
|---|---|---|
| Library | CryptoKit, part of iOS | BouncyCastle, `org.bouncycastle:bcprov-jdk18on`. The app has no such library yet |
| Suite | `HPKE.Ciphersuite(kem: .Curve25519_HKDF_SHA256, kdf: .HKDF_SHA256, aead: .AES_GCM_256)` | `HPKE(mode_base, kem_X25519_SHA256, kdf_HKDF_SHA256, aead_AES_GCM256)` |
| Seal | `HPKE.Sender(recipientKey:ciphersuite:info:)`, `encapsulatedKey + seal(_:authenticating: aad)` | `setupBaseS(key, info)`, `getEncapsulation() + seal(aad, plain)` |
| Open | `HPKE.Recipient(privateKey:ciphersuite:info:encapsulatedKey:)`, `open(_:authenticating: aad)` | `setupBaseR(enc, keyPair, info)`, `open(aad, ciphertext)` |

Tink does not fit: its `HybridEncrypt` takes no `aad`.

### The report

UTF-8 JSON. The desk does not open a report with a field that is not here.

```json
{
  "version": 1,
  "wish": false,
  "words": "The button Paid does nothing.",
  "app": "Caboose 0.21.1, Pixel 9, Android 16",
  "page": "bills",
  "server": "Ollama, LFM3 8B",
  "answer": { "words": "The bill is paid.", "picture": false },
  "reply_public_key": "<base64url>"
}
```

| Field | Needed | Rule |
|---|---|---|
| `version` | Yes | `1` |
| `wish` | Yes | `true` for a wish, which has no `page`, `server` or `answer` |
| `words` | Yes | At most 10,000 characters. Not blank, unless there is an `answer` |
| `app` | No | Version, phone and system, at most 200 characters |
| `page` | No | An `id` from `pages` in `reports.json` |
| `server` | No | Kind of server and name of the model, at most 200 characters |
| `answer` | No | The answer it is about. `words` has at most 20,000 characters. `picture` is `true` when it was a picture, and may be left out |
| `reply_public_key` | Yes | An X25519 public key, 32 bytes, made by the phone for this report alone |
| `reply_to` | No | Only in a reply: the `id` of the first report |

A field that has nothing to say is left out, never `null`. Characters are counted as UTF-16 units: `length` in Kotlin, `utf16.count` in Swift. The phone keeps the private half of the reply key with the report. The public half stands only inside the seal, so nobody but our desk can write an answer that opens.

### The answer

```json
{ "version": 1, "state": "fixed", "message": "Repaired in 0.21.2." }
```

`message` is plain text of at most 2,000 characters and can be empty. `state` is the same as outside the seal. When they differ, the one inside counts.

## Sizes and times

| What | Value |
|---|---|
| Sealed report | 48 to 131,072 bytes before base64url |
| Sealed answer | 48 to 8,192 bytes before base64url |
| Leave | 5 a minute from one network, 300 a day (UTC) from everybody |
| Ask and Take back together | 30 a minute from one network |
| Sealed report in the box | Until the desk has confirmed it, at most 30 days after it was left. Then the state is `lost`, and the box deletes the sealed report within an hour |
| Number, hash of the key, state and sealed answer | 180 days after it was left. Then the box says `404`, and deletes them within an hour |
| Number of a report taken back | 30 days after that |
| Report at the desk | 90 days after the matter was closed, at most 180 days after it was left. See [The desk](#the-desk) |

Not built, and kept free for pictures: `POST /v1/reports/<id>/pictures` and the purpose `picture`.

## What the box holds

The fields of a report as it was left (without the sealed report once the desk has it), the state, the times, the lease of a fetch and the sealed answer. Beside them: how many reports came today, and the numbers of reports that were taken back.

- **The internet address** is the key of Cloudflare's counter for a minute: the whole IPv4 address, or the first 64 bits of an IPv6 address. The box writes it neither into the database nor into a log. Cloudflare does not say how long it keeps the counter itself. It counts in each of its places apart and does not promise an exact count, so a few more than 5 can pass.
- **Logs** are switched off in `wrangler.jsonc`, since a new Worker otherwise keeps the address and the headers of each request. The box writes no log of its own.
- **Copies of deleted data.** D1 keeps a history to restore from, which cannot be switched off: [7 days on the free plan, 30 days on the paid one](https://developers.cloudflare.com/d1/reference/time-travel/). A deleted report is in it, sealed, for that long.
- **Place.** The database is made with the [jurisdiction EU](https://developers.cloudflare.com/d1/configuration/data-location/), which cannot be added later. It says where the data is stored and processed by D1. The Worker itself runs near the phone, anywhere in the world, and sees only the sealed report.

D1 was chosen over a Durable Object because the history of the latter is [30 days](https://developers.cloudflare.com/durable-objects/api/sqlite-storage-api/).

### Limits of the free plan

| Limit | Value | When it is reached |
|---|---|---|
| [Requests](https://developers.cloudflare.com/workers/platform/limits/) | 100,000 a day for all Workers of the account | Cloudflare answers with a page of its own until midnight UTC. The website is not touched: static files do not count |
| Computing time | 10 ms a request | The request ends with a page of Cloudflare. The box opens nothing. The largest report takes about 1 ms to check, and a fetch hands out 5 reports, about 4 ms at their largest, measured on a computer |
| [Rows](https://developers.cloudflare.com/d1/platform/pricing/) | 5 million read and 100,000 written a day | `503 unavailable` until midnight UTC |
| [Size of the database](https://developers.cloudflare.com/d1/platform/limits/) | 500 MB | `503 unavailable`. Reached when 300 reports of the largest size come each day and nobody fetches for 9 days |

One person can use up the 300 places of a day: 5 a minute take an hour, and more networks are faster. The box does not hold who sent what, so it cannot tell them apart. Reports of others then go by mail or wait for the next day.

## What the desk sends

`POST` with `Authorization: Bearer <DESK_SECRET>`. Without a secret of at least 32 characters in its settings, the box answers `503 unavailable`; with a wrong one, `401 unauthorized`.

| Path | Body | Answer |
|---|---|---|
| `/v1/desk/fetch` | None | `{"reports":[{"id","key_id","sealed_report","created_at","lease_id"}],"taken_back":["<id>"]}` |
| `/v1/desk/confirm` | `{"reports":[{"id","lease_id"}]}` | `{"confirmed":1}` |
| `/v1/desk/answer` | `{"id","state","sealed_answer"}` | `{"answered_at":1798500000}`, or `404 not_found` |

- A fetch gives the 5 oldest reports and leases them for 5 minutes. Without a confirmation they come again after that, so a crash loses nothing.
- `taken_back` comes with every fetch for 30 days, not only once. So a second desk, or a run that was still writing, hears it too. A desk has to run at least once in 30 days, or reports are lost and those taken back stay at the desk until their time is over.
- A confirmation is taken with the lease of the latest fetch, also when the 30 days ended in between.

## The desk

Needs Node 24 and `make reports/install` once. Then `npm --prefix reports run desk` lists the commands.

| Command | Does |
|---|---|
| `keygen` | Makes a key pair in a private folder and prints the public half. Never writes over a key |
| `fetch` | Empties the box: each report into a file of its own. Deletes the files of reports that were taken back, and does what `tidy` does, also when the box cannot be reached |
| `open` | Tries a report again that did not open |
| `show` | Prints a report with its replies, or a reply with its first report, the oldest first. Says on which day each is deleted here |
| `answer` | Seals a state and the text from standard input, and sends them |
| `delete` | Deletes all files of a report here |
| `tidy` | Deletes the reports whose time is over. Says which is next, and on which day |

- The secret of the box comes from `CABOOSE_DESK_SECRET`, never from an argument. The desk speaks only `https` and follows no redirect.
- A report is on the disk before the box is told to delete its copy.
- A report that does not open, because its key is not here or it comes from a newer app, is kept sealed as `<id>.sealed` with the reason. After the cause is gone, `open` reads it.
- After opening, the desk checks every field and takes out keys, passwords and codes once more, by the rules of `Report.clean` in the apps.
- What a report says is text of a stranger. It is never run, opened or used as a file name. On the terminal it has no control characters, and each line starts with a bar.
- Folders and files are for their owner only. The desk refuses a folder or a key that others can read.
- A report and its replies are one matter. `there_already`, `wont_do` and `fixed` close it; another answer or a new reply after that opens it again. All reports of a matter are deleted 90 days after it was closed, and each at the latest 180 days after it was left, also when nobody answered or it never opened. The file goes as a whole, with our answer in it.

## Dependencies

`hpke` is the only one that runs with real reports, and only at the desk. The box has none. The others are for tests and for putting the box online. All are pinned, and `package-lock.json` holds the checksum of each.

| Package | Licence | Size | Why |
|---|---|---|---|
| `hpke` | MIT | 0.3 MB | HPKE on the cryptography of Node, without dependencies of its own |
| `wrangler` | MIT or Apache-2.0 | 12 MB, and 153 MB for the local runtime `workerd` | Runs the box on this computer for tests, and deploys it |
| `@cloudflare/vitest-plugin`, `vitest` | MIT | 13 MB | Tests inside that runtime |
| `typescript`, `@cloudflare/workers-types`, `@types/node` | Apache-2.0, MIT | 41 MB | Check of the types |

`wrangler` brings `sharp` with `libvips`, which is under LGPL-3.0. It is only on the computer of whoever runs the tests, and is not shipped.
