package com.vktea.msg;

import org.junit.Test;

import static org.junit.Assert.*;

/** Synthetic clock only; no account or network is touched. */
public class TypingStateTest {
    private static final class FakeClock implements TypingState.Clock {
        long now;
        @Override public long now() { return now; }
    }

    @Test public void authorStopsTypingSevenSecondsAfterTheLastSignal() {
        FakeClock clock = new FakeClock();
        TypingState state = new TypingState(clock);
        assertTrue(state.touch(7));
        assertFalse(state.touch(7));
        clock.now = 6000;
        state.touch(7);
        clock.now = 12999;
        assertTrue(state.isTyping());
        assertEquals(1, state.nextExpiry());
        clock.now = 13000;
        assertFalse(state.isTyping());
        assertEquals(-1, state.nextExpiry());
    }

    @Test public void messageAndClearHideTypingImmediately() {
        TypingState state = new TypingState(new FakeClock());
        state.touch(7);
        state.touch(8);
        assertTrue(state.stop(7));
        assertFalse(state.stop(7));
        assertEquals(1, state.users().size());
        state.clear();
        assertTrue(state.users().isEmpty());
    }

    @Test public void ownStatusIsThrottledToFiveSeconds() {
        FakeClock clock = new FakeClock();
        TypingState state = new TypingState(clock);
        clock.now = 1000;
        assertTrue(state.readyToSend());
        clock.now = 5999;
        assertFalse(state.readyToSend());
        clock.now = 6000;
        assertTrue(state.readyToSend());
        clock.now = 500;
        assertFalse(state.readyToSend());
    }

    @Test public void namesFollowTheCoffeeShortForm() {
        assertEquals("Иван П.", TypingState.name("Иван", "Петров"));
        assertEquals("Иван", TypingState.name(" Иван ", ""));
        assertEquals("Александра Алекс А.", TypingState.name("Александра Александровна", "Алексеева"));
        assertEquals("?", TypingState.name(null, " "));
    }
}
