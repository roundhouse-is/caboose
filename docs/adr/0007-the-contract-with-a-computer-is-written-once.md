---
type: Decision
title: The contract with a computer is written once
description: The contract between the phone apps and Caboose on a computer is written in Rust in the desktop project, generated for Kotlin and Swift, and held by vectors that all three test suites read.
status: stable
tags: [adr, contract, desktop, android, ios]
---

# The contract with a computer is written once

## Context

Caboose on a computer is to help both phones, see [Your computer](../design/your-computer.md). Three programs in three languages then have to mean the same: Rust at the computer, Kotlin on Android, Swift on the iPhone. The program for the computer is a project of its own. Nothing of the contract is in the phone apps yet.

## Decision

The types of the contract are written in Rust, in the desktop project. Kotlin and Swift are generated from them. The phone project holds copies of the generated files and does not change them by hand. Their first line names the commit of the desktop project they came from.

Vectors, files with example data, are written there too and copied to the test data in the Android tree. The tests of the iPhone app read that tree already. All three test suites read the same vectors.

## Options

| Option | For | Against |
|---|---|---|
| Written in Rust, generated | One place to change. A type cannot differ between the two phones | The generator sets limits on how a type may look |
| Written by hand in each app, held by vectors | No generator. Other rules the two apps share are done this way | The same types are written three times |
| MCP between phone and computer | Both apps speak it already | A card needs facts in fields, a list of files must go past the AI, and Stop, Undo and news have no place in it |

## Consequences

- A change to the contract starts in the desktop project. Its checks are to generate again and to fail when the result differs.
- The contract has types of its own, apart from the inner types of the computer's program, which must not hold contents.
- Each side says which versions it speaks, because phone and computer are updated at different times.
- If the generator turns out not to fit, the types are written by hand in both apps, and the same vectors keep them equal. Whether the generated code compiles in both apps is checked first.
- [The app is the MCP client](0001-mcp-client-on-device.md) stays as it is. The computer is no MCP server.
