#include "autoclose.h"

#include "time_util.h"

namespace gate {

const char* autoCloseStateName(AutoCloseState s) {
  switch (s) {
    case AutoCloseState::Disabled: return "off";
    case AutoCloseState::Idle: return "idle";
    case AutoCloseState::Counting: return "counting";
    case AutoCloseState::Closing: return "closing";
    default: return "failed";
  }
}

void AutoClose::startCounting(uint32_t now) {
  state_ = AutoCloseState::Counting;
  deadline_ = now + (uint32_t)delayS_ * 1000u;
}

void AutoClose::extendTo(uint32_t deadline) {
  if (static_cast<int32_t>(deadline - deadline_) > 0) deadline_ = deadline;
}

void AutoClose::setDelay(uint16_t seconds, GateState gate, uint32_t now) {
  delayS_ = seconds;
  if (seconds == 0) {
    state_ = AutoCloseState::Disabled;
    closeFailed_ = false;
    return;
  }
  if (state_ == AutoCloseState::Disabled) {
    state_ = AutoCloseState::Idle;
    if (gate == GateState::Open && armed_) startCounting(now);
  }
}

void AutoClose::onGate(GateState gate, uint32_t now) {
  if (gate == GateState::Closed) armed_ = false;  // the next opening starts unowned
  switch (state_) {
    case AutoCloseState::Disabled:
      return;
    case AutoCloseState::Idle:
      if (gate == GateState::Open && armed_) startCounting(now);  // remote/panel openings: not ours
      return;
    case AutoCloseState::Counting:
      if (gate != GateState::Open) state_ = AutoCloseState::Idle;  // closed by remote, reversed, ...
      return;
    case AutoCloseState::Closing:
    case AutoCloseState::Failed:
      if (single_) {
        // Only the closed reed ends it: open/between may just be the gate between our pulses.
        if (gate == GateState::Closed) {
          state_ = AutoCloseState::Idle;
          closeFailed_ = false;
        }
        return;
      }
      if (gate == GateState::Closed) {
        state_ = AutoCloseState::Idle;
        closeFailed_ = false;
      } else if (gate == GateState::Open) {
        startCounting(now);  // reversed by a photocell, or opened again: try again after N s
      }
      return;
  }
}

void AutoClose::onOpenCommand(GateState gate, uint32_t now) {
  armed_ = true;
  if (state_ == AutoCloseState::Counting) {
    extendTo(now + (uint32_t)delayS_ * 1000u);
  } else if (state_ == AutoCloseState::Idle && gate == GateState::Open) {
    startCounting(now);  // already open (e.g. by the remote) and the app opened it again: ours now
  } else if (single_ && gate == GateState::Open &&
             (state_ == AutoCloseState::Closing || state_ == AutoCloseState::Failed)) {
    startCounting(now);  // a car wants in while the gate stands open: give it the full time again
  }
}

void AutoClose::hold(uint16_t seconds, uint32_t now) {
  if (state_ == AutoCloseState::Counting) extendTo(now + (uint32_t)seconds * 1000u);
}

bool AutoClose::tickSingle(uint32_t now) {
  if (!reached(now, nextAt_)) return false;
  if (inGap_) {  // the pause after a failed round is over: start the next one
    inGap_ = false;
    round_++;
    pulsesSent_ = 0;
    return true;
  }
  if (pulsesSent_ < step_.pulses) return true;  // not closed yet: one more pulse
  if (round_ < step_.rounds) {
    inGap_ = true;
    nextAt_ = now + step_.roundGapMs;
    return false;
  }
  state_ = AutoCloseState::Failed;
  closeFailed_ = true;
  return false;
}

bool AutoClose::tick(uint32_t now) {
  if (state_ == AutoCloseState::Counting) return reached(now, deadline_);
  if (single_ && state_ == AutoCloseState::Closing) return tickSingle(now);
  if (state_ == AutoCloseState::Closing && reached(now, closeTimeout_)) {
    state_ = AutoCloseState::Failed;
    closeFailed_ = true;
  }
  return false;
}

void AutoClose::onCloseIssued(GateState gate, uint32_t now) {
  if (!enabled() || gate == GateState::Closed) return;
  if (single_) {
    if (state_ != AutoCloseState::Closing) {  // the first pulse of a close
      state_ = AutoCloseState::Closing;
      round_ = 1;
      pulsesSent_ = 0;
      inGap_ = false;
    }
    pulsesSent_++;
    nextAt_ = now + step_.waitMs;
    return;
  }
  state_ = AutoCloseState::Closing;
  closeTimeout_ = now + closeTimeoutMs_;
}

int32_t AutoClose::secondsLeft(uint32_t now) const {
  if (state_ != AutoCloseState::Counting) return -1;
  int32_t ms = static_cast<int32_t>(deadline_ - now);
  if (ms <= 0) return 0;
  return (ms + 999) / 1000;
}

}  // namespace gate
