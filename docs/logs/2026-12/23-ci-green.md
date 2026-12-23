---
type: Log Entry
title: "Test stores make no Core Data link directories; Android test limit raised"
description: "iPhone unit tests remove the external-storage option from the test store schema, so saved test stores make no .LINKS entries or support folders, while the Android unit-test timeout stays at 15 minutes so only a hang is stopped."
tags: [log, contribution, ci, tests, android, ios]
kind: Update
status: stable
---

[Checks on GitHub](../../contribution/ci.md) describes the checks. On the Mac, in one test process, opening a saved store made no `tmp/.LINKS` entry; the first save made one empty `.LINKS/<UUID>` directory, and Core Data removed it 0 to 13 ms after the container was let go (a few entries waited 8 to 13 ms for a later cleanup; 20 stores left none after `clean()`). An in-memory temporary store made none. Opening a store with 300 old `.LINKS` directories present took 117.4 ms against 9.3 ms with none, and 300 fresh synthetic directories were not removed. A full iPhone unit-test run opened 763 containers: 320 saved, 442 temporary and one direct old-schema store. The GitHub queue stands are inferred, not measured here, to come from `_PFGarbageManager` cleanup walking the `.LINKS` directories that saved stores with external storage make; after a full run the temporary folder held 264 to 296 empty directories in `tmp/.LINKS`, and the samples hold no path.

The test bundle now removes the external-storage option from `Store.schema` at load, so a saved test store keeps the same app models with data inline (a 2 MB `Attached` reloaded at 2,000,000 bytes) and creates no `.LINKS` entry or `.caboose_SUPPORT` folder. The real store and the models are unchanged. `TempStore` tracks the weak `ModelContainer` and removes each released folder when the next store is made and the rest at the end of the run. `TempStoreTests` makes five stores, checks that no `.LINKS` directory appeared and that `clean()` removes those exact folders; it has no queue semaphore or time bound. A full `CabooseTests` run with the queue probe on passed 2548 tests in 271 suites in 447 s with no `QUEUE_STALL`, leaving 0 `.LINKS` entries and 0 `.caboose_SUPPORT` folders (the log showed both `DriveTests` marks). On our Mac the old way did not stall either: 150 stores with a 2 MB `Attached` took 1859 ms and 300 took 3976 ms, without `QUEUE_STALL`; extra disk load was not tried.

The two Android unit-test tasks run at once and took 3 min 10.61 s and 3 min 12.19 s here, 3 min 17 s wall on 23 December 2026. On GitHub's slower runner the green runs took close to 5 minutes, and on 23 December 2026 both were cut at 5 without a failed test. The `Test` timeout is 15 minutes while the job allows 45, and the comment says those numbers.
