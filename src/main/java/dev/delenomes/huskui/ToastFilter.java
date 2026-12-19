package dev.delenomes.huskui;

public final class ToastFilter {
	private ToastFilter() {}

	public static boolean hidden() {
		return RaidSession.current() != null;
	}
}
