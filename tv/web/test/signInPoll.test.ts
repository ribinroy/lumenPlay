/** Sign-in polls (core SignInPollTest): blips are ridden out, a gone code is "expired", a refusal ends the poll. */
import { describe, expect, it } from "vitest";
import { HttpError, NetworkError } from "../src/http";
import { MAX_POLL_FAILURES, PollFailures, pollVerdict } from "../src/signInPoll";

describe("sign-in poll", () => {
  it("verdicts", () => {
    expect(pollVerdict(new NetworkError("connect", "Failed to fetch"))).toBe("transient");
    expect(pollVerdict(new HttpError(0, "timeout"))).toBe("transient");
    expect(pollVerdict(new HttpError(503, "x"))).toBe("transient");
    expect(pollVerdict(new HttpError(429, "x"))).toBe("transient");
    expect(pollVerdict(new HttpError(404, "x"))).toBe("expired");
    expect(pollVerdict(new HttpError(410, "x"))).toBe("expired");
    expect(pollVerdict(new HttpError(401, "x"))).toBe("fatal");
    expect(pollVerdict(new SyntaxError("garbled"))).toBe("fatal");
  });

  it("rides out up to MAX_POLL_FAILURES in a row; an answer resets the count", () => {
    const f = new PollFailures();
    for (let i = 0; i < MAX_POLL_FAILURES; i++) expect(f.failed(new HttpError(502, "x"))).toBe("again");
    f.ok();
    for (let i = 0; i < MAX_POLL_FAILURES; i++) expect(f.failed(new NetworkError("read", "x"))).toBe("again");
    expect(f.failed(new HttpError(503, "x"))).toBe("fatal");
  });

  it("a gone code or a refusal ends it at once", () => {
    expect(new PollFailures().failed(new HttpError(404, "x"))).toBe("expired");
    expect(new PollFailures().failed(new HttpError(403, "x"))).toBe("fatal");
  });
});
