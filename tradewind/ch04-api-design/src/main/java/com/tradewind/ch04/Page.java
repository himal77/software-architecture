package com.tradewind.ch04;

import java.util.List;

/** Envelope for list endpoints. {@code nextCursor == null} means "you reached the end". */
public record Page<T>(List<T> data, String nextCursor) {
}
