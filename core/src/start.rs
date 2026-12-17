//! The answer `concord_start` gave when the library was loaded, and what a session id means
//! given that answer. Kept free of JNI so it is tested on the host.

use std::sync::atomic::{AtomicI32, Ordering};

/// `concord_start` has not answered yet.
pub const UNSETTLED: i32 = i32::MIN;
/// `concord_start`'s answer when the core could not start.
pub const NOT_STARTED: i32 = -1;

static START: AtomicI32 = AtomicI32::new(UNSETTLED);

pub fn record(answer: i32) {
    START.store(answer, Ordering::Release);
}

pub fn answer() -> i32 {
    START.load(Ordering::Acquire)
}

/// Why no session could be opened.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum OpenError {
    /// The core runs, yet refused the session.
    Refused,
    /// The core did not start when the library loaded.
    NotStarted,
    /// The start answered something the C ABI does not define.
    Unsettled,
}

impl OpenError {
    pub fn message(self) -> &'static str {
        match self {
            Self::Refused => "the core runs but opened no session",
            Self::NotStarted => "the core did not start",
            Self::Unsettled => "the core start did not settle",
        }
    }
}

/// The session `concord_open_callback` returned, checked against the start's answer.
pub fn session_of(start: i32, session: u64) -> Result<u64, OpenError> {
    match (session, start) {
        (0, 0) => Err(OpenError::Refused),
        (0, NOT_STARTED) => Err(OpenError::NotStarted),
        (0, _) => Err(OpenError::Unsettled),
        (session, _) => Ok(session),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn an_opened_session_is_returned_whatever_the_start_answered() {
        assert_eq!(session_of(0, 7), Ok(7));
        assert_eq!(session_of(NOT_STARTED, 7), Ok(7));
        assert_eq!(session_of(UNSETTLED, 7), Ok(7));
    }

    #[test]
    fn no_session_is_an_error_named_by_the_start_answer() {
        assert_eq!(session_of(0, 0), Err(OpenError::Refused));
        assert_eq!(session_of(NOT_STARTED, 0), Err(OpenError::NotStarted));
        assert_eq!(session_of(UNSETTLED, 0), Err(OpenError::Unsettled));
        assert_eq!(session_of(3, 0), Err(OpenError::Unsettled));
    }

    #[test]
    fn the_recorded_answer_is_read_back() {
        record(0);
        assert_eq!(answer(), 0);
    }
}
