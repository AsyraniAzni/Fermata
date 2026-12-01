package me.aap.fermata.addon.web;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * The return to full screen after an interruption (e.g. the LaneWatch camera taking the car screen) is
 * a behaviour of the view lifecycle, not of a pure function: it cannot be exercised without a device.
 * These tests read the sources and assert the declarations it depends on, so that a change that breaks
 * it fails here instead of in the car.
 * <p>
 * In the car the activity is not necessarily paused, so the window focus change is the signal that
 * matters. The old code restored on resume with a single request that the page may silently refuse.
 */
public class FullScreenRestoreTest {
	private static final Path WEB = Paths.get("src/main/java/me/aap/fermata/addon/web");

	private static String read(Path p) throws IOException {
		// Files.readString is not in the Android API stubs these unit tests compile against
		StringBuilder b = new StringBuilder();
		try (java.io.Reader r = new java.io.InputStreamReader(
				Files.newInputStream(p), StandardCharsets.UTF_8)) {
			char[] buf = new char[8192];
			for (int n; (n = r.read(buf)) > 0; ) b.append(buf, 0, n);
		}
		return b.toString();
	}

	private static String fragment() throws IOException {
		return read(WEB.resolve("WebBrowserFragment.java"));
	}

	private static String chrome() throws IOException {
		return read(WEB.resolve("FermataChromeClient.java"));
	}

	private static String webView() throws IOException {
		return read(WEB.resolve("FermataWebView.java"));
	}

	/**
	 * A pause is an interruption: full screen is remembered before it is given up, or nothing knows it
	 * is owed when the page comes back.
	 */
	@Test
	public void pauseRemembersFullScreenBeforeExiting() throws IOException {
		String src = fragment();
		int off = src.indexOf("onPageOffScreen()");
		int exit = src.indexOf("chrome.exitFullScreen()");
		assertTrue("onPause must call onPageOffScreen()", off >= 0);
		assertTrue("onPause must still exit full screen", exit >= 0);
		assertTrue("onPageOffScreen() must come before exitFullScreen()", off < exit);
	}

	/**
	 * The return must go through onPageOnScreen(), which schedules the verified retries, and must not
	 * call enterFullScreen() directly: a single request the page refuses leaves it broken for good.
	 */
	@Test
	public void resumeUsesTheVerifiedRestore() throws IOException {
		String src = fragment();
		assertTrue("onResume must restore via onPageOnScreen()", src.contains("onPageOnScreen()"));
		// Scoped to onResume: the settings menu legitimately calls enterFullScreen() by itself
		int i = src.indexOf("public void onResume()");
		assertTrue("onResume not found", i >= 0);
		int end = src.indexOf("protected void registerListeners", i);
		String resume = src.substring(i, (end > i) ? end : src.length());
		assertFalse("onResume must not fire a bare enterFullScreen()",
				resume.contains("enterFullScreen()"));
	}

	/**
	 * Without a focus hook the car never reports the interruption: FemataWebView forces the window
	 * visibility to VISIBLE, so that callback cannot be used there.
	 */
	@Test
	public void webViewReportsFocusChanges() throws IOException {
		String src = webView();
		assertTrue("FermataWebView must override onWindowFocusChanged",
				src.contains("onWindowFocusChanged(boolean"));
		String focus = src.substring(src.indexOf("onWindowFocusChanged(boolean"));
		focus = focus.substring(0, Math.min(focus.length(), 600));
		assertTrue("a gained focus must restore full screen", focus.contains("onPageOnScreen()"));
		assertTrue("a lost focus must remember full screen", focus.contains("onPageOffScreen()"));
	}

	/**
	 * A full screen request can be refused silently, so the restore re-asks a bounded number of times
	 * and gives up rather than looping forever.
	 */
	@Test
	public void restoreRetriesAndGivesUp() throws IOException {
		String src = chrome();
		assertTrue("the restore must be scheduled", src.contains("private void scheduleRestore()"));
		assertTrue("the restore must be bounded", src.contains("MAX_RESTORE_ATTEMPTS"));
		int attempts = src.indexOf("MAX_RESTORE_ATTEMPTS");
		assertTrue("the bound must be checked before retrying",
				src.contains("restoreAttempt >= MAX_RESTORE_ATTEMPTS"));
		// scheduleRestore() must re-arm after asking, or the refusal is never noticed
		int ask = src.indexOf("enterFullScreen();", attempts);
		assertTrue("the retry must re-ask the page", ask >= 0);
		assertTrue("the retry must re-arm the timer",
				src.indexOf("scheduleRestore();", ask) > ask);
	}

	/**
	 * The automatic return must not fight the user: every deliberate exit clears the pending state.
	 */
	@Test
	public void deliberateExitsCancelTheRestore() throws IOException {
		String src = fragment();
		int clearCount = count(src, "clearFullScreenRestore()");
		assertTrue("back and the full screen button must both cancel the restore, found " + clearCount,
				clearCount >= 2);
	}

	/**
	 * A page-level full screen is restored through the same path, and the guard that decides whether it
	 * may open must not refuse while a restore is pending (the video may still be buffering).
	 */
	@Test
	public void youtubeGuardAllowsRestore() throws IOException {
		String src = read(WEB.resolve("yt/YoutubeChromeClient.java"));
		assertTrue("canEnterFullScreen must allow a pending restore",
				src.contains("isFullScreenRestorePending()"));
	}

	private static int count(String haystack, String needle) {
		int n = 0;
		for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + 1)) n++;
		return n;
	}
}
