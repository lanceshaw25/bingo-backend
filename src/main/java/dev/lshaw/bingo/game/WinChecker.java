package dev.lshaw.bingo.game;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.IntPredicate;

/**
 * Decides whether a card has won, given which numbers have been called.
 *
 * <p>A square is marked if it is the free center square or its number has been called. Called
 * numbers are passed as a predicate, so this works with {@code caller::isCalled} on the server or
 * {@code calledSet::contains} anywhere else. The predicate is never asked about
 * {@link BingoCard#FREE}.
 */
public final class WinChecker {

	private WinChecker() {
	}

	/**
	 * When a card first had Bingo.
	 *
	 * @param calledCount how many numbers had been called when the card's first line completed
	 * @param lines the lines that completed with that number (usually one)
	 */
	public record FirstBingo(int calledCount, List<WinningLine> lines) {
		public FirstBingo {
			lines = List.copyOf(lines);
		}
	}

	/**
	 * When the card first had Bingo, given the numbers in the order they were called; empty if it
	 * never did.
	 *
	 * <p>A line is complete once the last of its numbers is called, so it completed at the latest
	 * call position among its squares. The card's first Bingo is the earliest of those over all
	 * its lines. No replaying of the calls is needed.
	 */
	public static Optional<FirstBingo> firstBingo(BingoCard card, List<Integer> calledInOrder) {
		Objects.requireNonNull(card, "card");
		Objects.requireNonNull(calledInOrder, "calledInOrder");

		// calledAt[n] = how many numbers had been called when n was called (1 for the first call);
		// 0 if n has not been called.
		int[] calledAt = new int[Column.HIGHEST_NUMBER + 1];
		for (int i = 0; i < calledInOrder.size(); i++) {
			calledAt[calledInOrder.get(i)] = i + 1;
		}

		int earliest = Integer.MAX_VALUE;
		List<WinningLine> lines = new ArrayList<>();
		for (WinningLine line : WinningLine.values()) {
			int completedAt = completedAt(line, card, calledAt);
			if (completedAt < earliest) {
				earliest = completedAt;
				lines.clear();
			}
			if (completedAt == earliest && completedAt != Integer.MAX_VALUE) {
				lines.add(line);
			}
		}
		return lines.isEmpty() ? Optional.empty() : Optional.of(new FirstBingo(earliest, lines));
	}

	/** The call count at which the line completed, or {@code Integer.MAX_VALUE} if it has not. */
	private static int completedAt(WinningLine line, BingoCard card, int[] calledAt) {
		int last = 0;
		for (SquarePosition square : line.squares()) {
			if (card.isFree(square.row(), square.col())) {
				continue;
			}
			int at = calledAt[card.numberAt(square.row(), square.col())];
			if (at == 0) {
				return Integer.MAX_VALUE;
			}
			last = Math.max(last, at);
		}
		return last;
	}

	/** Whether the card has at least one complete winning line. */
	public static boolean hasBingo(BingoCard card, IntPredicate isCalled) {
		return !winningLines(card, isCalled).isEmpty();
	}

	/**
	 * Every complete winning line on the card, in {@link WinningLine} declaration order. Empty if
	 * the card has not won.
	 */
	public static List<WinningLine> winningLines(BingoCard card, IntPredicate isCalled) {
		Objects.requireNonNull(card, "card");
		Objects.requireNonNull(isCalled, "isCalled");

		List<WinningLine> lines = new ArrayList<>();
		for (WinningLine line : WinningLine.values()) {
			if (isComplete(line, card, isCalled)) {
				lines.add(line);
			}
		}
		return List.copyOf(lines);
	}

	private static boolean isComplete(WinningLine line, BingoCard card, IntPredicate isCalled) {
		for (SquarePosition square : line.squares()) {
			if (!isMarked(square, card, isCalled)) {
				return false;
			}
		}
		return true;
	}

	private static boolean isMarked(SquarePosition square, BingoCard card, IntPredicate isCalled) {
		// Check FREE first, so the predicate is only ever asked about real numbers.
		return card.isFree(square.row(), square.col())
				|| isCalled.test(card.numberAt(square.row(), square.col()));
	}
}
