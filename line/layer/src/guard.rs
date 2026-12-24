//! Cuts a phone that floods the streams.
//!
//! yamux counts bytes and not frames: 256 KiB of credit can arrive as 262,144 frames of one byte,
//! and each one costs memory until it is read. This follows the frames of a line from outside.

use std::collections::{HashMap, VecDeque};
use std::time::Duration;

use tokio::time::Instant;

use crate::pipe::Fault;

const HEAD: usize = 12;
/// So many frames of a stream may wait unread, however small they are.
const MOST_TINY: u64 = 4096;
/// Frames are tiny when they hold fewer bytes than this on average.
const TINY: u64 = 32;
/// Open streams, far more than there can be. Also so many frames for streams that nobody has opened:
/// that is no accident.
const MOST_OPEN: usize = 512;
const MOST_RESETS: usize = 2000;
const RESETS_WITHIN: Duration = Duration::from_secs(10);
/// The most credit that may come with a new stream.
const MOST_CREDIT: u32 = 16 * 1024 * 1024;

const DATA: u8 = 0;
const CREDIT: u8 = 1;
const SYN: u16 = 1;
const FIN: u16 = 4;
const RST: u16 = 8;

#[derive(Default)]
pub struct Guard {
    arriving: Walk,
    leaving: Walk,
    open: HashMap<u32, Open>,
    /// The last one that was opened, of the even ones and of the odd ones: each side has its own.
    /// What comes for an earlier one that is not open any more was on its way, and nobody keeps it.
    last: [Option<u32>; 2],
    /// Frames for streams that nobody has opened.
    strays: usize,
    resets: VecDeque<Instant>,
}

/// What came since this side last gave credit, and who has said that nothing more comes.
#[derive(Default)]
struct Open {
    frames: u64,
    bytes: u64,
    ended_there: bool,
    ended_here: bool,
}

impl Open {
    fn is_read(&mut self) {
        self.frames = 0;
        self.bytes = 0;
    }
}

/// False when there are too many.
fn opens(open: &mut HashMap<u32, Open>, last: &mut [Option<u32>; 2], stream: u32) -> bool {
    open.insert(stream, Open::default());
    let last = &mut last[stream as usize % 2];
    *last = (*last).max(Some(stream));
    if open.len() > MOST_OPEN {
        // The other side forgot to end these. Nothing here waits for more of them.
        open.retain(|_, stream| !stream.ended_here);
    }
    open.len() <= MOST_OPEN
}

struct Head {
    kind: u8,
    flags: u16,
    stream: u32,
    length: u32,
}

/// Finds the heads of the frames in bytes that arrive in any pieces.
#[derive(Default)]
struct Walk {
    head: Vec<u8>,
    skip: usize,
}

impl Walk {
    fn feed(&mut self, mut bytes: &[u8], mut found: impl FnMut(Head)) {
        while !bytes.is_empty() {
            let skipped = self.skip.min(bytes.len());
            self.skip -= skipped;
            bytes = &bytes[skipped..];
            let (more, rest) = bytes.split_at((HEAD - self.head.len()).min(bytes.len()));
            self.head.extend_from_slice(more);
            bytes = rest;
            if let [_, kind, f0, f1, s0, s1, s2, s3, l0, l1, l2, l3] = self.head[..] {
                let head = Head {
                    kind,
                    flags: u16::from_be_bytes([f0, f1]),
                    stream: u32::from_be_bytes([s0, s1, s2, s3]),
                    length: u32::from_be_bytes([l0, l1, l2, l3]),
                };
                self.head.clear();
                if kind == DATA {
                    self.skip = head.length as usize;
                }
                found(head);
            }
        }
    }
}

impl Guard {
    pub fn arrives(&mut self, bytes: &[u8]) -> Result<(), Fault> {
        let Self {
            arriving,
            open,
            last,
            strays,
            resets,
            ..
        } = self;
        let mut fault = None;
        arriving.feed(bytes, |head| {
            if head.flags & SYN != 0 && head.kind == CREDIT && head.length > MOST_CREDIT {
                fault = Some(Fault::Streams);
            }
            if head.flags & SYN != 0 && !opens(open, last, head.stream) {
                fault = Some(Fault::Flood);
            }
            if head.flags & RST != 0 {
                open.remove(&head.stream);
                let now = Instant::now();
                resets.push_back(now);
                while resets.front().is_some_and(|at| now - *at > RESETS_WITHIN) {
                    resets.pop_front();
                }
                if resets.len() > MOST_RESETS {
                    fault = Some(Fault::Flood);
                }
            } else if head.kind == DATA && head.length > 0 {
                if let Some(stream) = open.get_mut(&head.stream) {
                    stream.frames += 1;
                    stream.bytes += u64::from(head.length);
                    if stream.frames > MOST_TINY && stream.bytes < stream.frames * TINY {
                        fault = Some(Fault::Flood);
                    }
                } else if last[head.stream as usize % 2].is_none_or(|last| last < head.stream) {
                    *strays += 1;
                    if *strays > MOST_OPEN {
                        fault = Some(Fault::Flood);
                    }
                }
            }
            if head.flags & FIN != 0
                && let Some(stream) = open.get_mut(&head.stream)
            {
                stream.ended_there = true;
                if stream.frames < 64 {
                    stream.is_read();
                }
                if stream.ended_here {
                    open.remove(&head.stream);
                }
            }
        });
        fault.map_or(Ok(()), Err)
    }

    pub fn leaves(&mut self, bytes: &[u8]) {
        let Self {
            leaving,
            open,
            last,
            ..
        } = self;
        leaving.feed(bytes, |head| {
            if head.flags & SYN != 0 {
                opens(open, last, head.stream);
            }
            let Some(stream) = open.get_mut(&head.stream) else {
                return;
            };
            if head.kind == CREDIT || head.flags & FIN != 0 {
                stream.is_read();
            }
            stream.ended_here |= head.flags & FIN != 0;
            if head.flags & RST != 0 || (stream.ended_here && stream.ended_there) {
                open.remove(&head.stream);
            }
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn frame(kind: u8, flags: u16, stream: u32, length: u32) -> Vec<u8> {
        let mut frame = vec![0, kind];
        frame.extend(flags.to_be_bytes());
        frame.extend(stream.to_be_bytes());
        frame.extend(length.to_be_bytes());
        if kind == DATA {
            frame.resize(HEAD + length as usize, 7);
        }
        frame
    }

    /// The phone has opened stream 1.
    fn opened() -> Guard {
        let mut guard = Guard::default();
        assert_eq!(guard.arrives(&frame(CREDIT, SYN, 1, 0)), Ok(()));
        guard
    }

    /// Questions that were answered before they were read. The rest of each was on its way.
    #[test]
    fn what_comes_late_for_streams_that_are_over_is_fine() {
        for over in [RST, FIN] {
            let mut guard = Guard::default();
            for number in 0..MOST_OPEN as u32 * 3 {
                let stream = number * 2 + 1;
                assert_eq!(guard.arrives(&frame(DATA, SYN, stream, 50)), Ok(()));
                guard.leaves(&frame(DATA, over, stream, 0));
                assert_eq!(guard.arrives(&frame(DATA, 0, stream, 50)), Ok(()));
                assert_eq!(guard.arrives(&frame(DATA, FIN, stream, 0)), Ok(()));
                assert_eq!(guard.arrives(&frame(DATA, 0, stream, 50)), Ok(()));
            }
            assert!(guard.open.is_empty(), "nothing of them is kept");
        }
    }

    #[test]
    fn a_stream_that_was_answered_can_still_be_a_flood() {
        let mut guard = opened();
        guard.leaves(&frame(DATA, FIN, 1, 0));
        let flood = frame(DATA, 0, 1, 1).repeat(MOST_TINY as usize + 1);
        assert_eq!(guard.arrives(&flood), Err(Fault::Flood));
    }

    #[test]
    fn too_many_open_streams_are_a_flood_and_answered_ones_are_not() {
        for is_answered in [false, true] {
            let mut guard = Guard::default();
            let noticed = (0..MOST_OPEN as u32 * 3).position(|number| {
                let stream = number * 2 + 1;
                let opened = guard.arrives(&frame(DATA, SYN, stream, 1));
                if is_answered {
                    guard.leaves(&frame(DATA, FIN, stream, 0));
                }
                opened.is_err()
            });
            assert_eq!(noticed, (!is_answered).then_some(MOST_OPEN));
            assert!(guard.open.len() <= MOST_OPEN + 1);
        }
    }

    #[test]
    fn a_flood_of_tiny_frames_is_noticed_in_any_pieces() {
        for size in [1, 5, 13, 1000] {
            let mut guard = opened();
            let flood = frame(DATA, 0, 1, 1).repeat(MOST_TINY as usize + 1);
            let noticed = flood
                .chunks(size)
                .any(|piece| guard.arrives(piece).is_err());
            assert!(noticed, "in pieces of {size}");
        }
    }

    #[test]
    fn tiny_frames_that_are_read_are_fine() {
        let mut guard = opened();
        for _ in 0..10 {
            let some = frame(DATA, 0, 1, 1).repeat(MOST_TINY as usize / 2);
            assert_eq!(guard.arrives(&some), Ok(()));
            guard.leaves(&frame(CREDIT, 0, 1, 1000));
        }
    }

    #[test]
    fn a_big_file_is_fine() {
        let mut guard = opened();
        let piece = frame(DATA, 0, 1, 1000);
        for _ in 0..MOST_TINY * 2 {
            assert_eq!(guard.arrives(&piece), Ok(()));
        }
    }

    #[tokio::test(start_paused = true)]
    async fn streams_opened_and_dropped_in_a_row_are_a_flood() {
        let mut guard = Guard::default();
        let reset = frame(CREDIT, RST, 1, 0);
        for _ in 0..MOST_RESETS {
            assert_eq!(guard.arrives(&reset), Ok(()));
        }
        tokio::time::advance(RESETS_WITHIN + Duration::from_millis(1)).await;
        for _ in 0..MOST_RESETS {
            assert_eq!(guard.arrives(&reset), Ok(()));
        }
        assert_eq!(guard.arrives(&reset), Err(Fault::Flood));
    }
}
