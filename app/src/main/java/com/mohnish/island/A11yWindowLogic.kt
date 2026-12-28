package com.mohnish.island

/**
 * Pure window-query policy for the accessibility service
 * (GitHub #6 ANR fix). No Android imports: unit-testable.
 *
 * Root cause: AccessibilityWindowInfo.getRoot() (and
 * getRootInActiveWindow()) is a synchronous Binder IPC. For a
 * window owned by THIS process the system asks our own
 * ViewRootImpl accessibility controller, which posts the
 * request to our main thread and waits for it. Calling
 * getRoot() on our own overlay/activity window FROM the main
 * thread therefore self-deadlocks until the IPC/ANR timeout.
 *
 * Two defences, both required:
 *  1. Never query the root of an accessibility-overlay window:
 *     that is our own island (TYPE_ACCESSIBILITY_OVERLAY is
 *     only creatable by an accessibility service) and no scan
 *     ever needs another service's overlay root either. This
 *     decision uses only AccessibilityWindowInfo.type, which
 *     is local metadata - no IPC, safe before getRoot().
 *  2. Every remaining window/root query runs on a background
 *     executor, because an own TYPE_APPLICATION window (our
 *     settings activity, app-overlay popup) cannot be told
 *     apart from another app's window before getRoot() - the
 *     window info carries no package name. Off the main
 *     thread the IPC can be answered by the main thread, so
 *     no deadlock is possible.
 */
object A11yWindowLogic {
    // AccessibilityWindowInfo type values (stable AOSP ints,
    // duplicated here to keep this file Android-free).
    const val TYPE_APPLICATION = 1
    const val TYPE_INPUT_METHOD = 2
    const val TYPE_SYSTEM = 3
    const val TYPE_ACCESSIBILITY_OVERLAY = 4
    const val TYPE_SPLIT_SCREEN_DIVIDER = 5
    const val TYPE_MAGNIFICATION_OVERLAY = 6

    /**
     * May getRoot() be called on a window of this type at all?
     * Accessibility/magnification overlays are skipped before
     * any IPC: ours would self-deadlock on the main thread,
     * and no scan (payment, Maps, foreground, recorder, call)
     * reads overlay roots.
     */
    fun mayQueryRoot(windowType: Int): Boolean =
        windowType != TYPE_ACCESSIBILITY_OVERLAY &&
            windowType != TYPE_MAGNIFICATION_OVERLAY

    /** True for the window type our own island overlay uses. */
    fun isOwnOverlayType(windowType: Int): Boolean =
        windowType == TYPE_ACCESSIBILITY_OVERLAY

    /**
     * Coalescing gate for background scans: at most one run in
     * flight; requests arriving during a run collapse into a
     * single trailing rerun (which re-reads live window state,
     * so no event is lost) instead of piling up on the
     * executor queue behind stale work.
     */
    class ScanGate {
        private var running = false
        private var dirty = false

        /** True = caller must start a run now. */
        @Synchronized
        fun request(): Boolean {
            if (running) {
                dirty = true
                return false
            }
            running = true
            return true
        }

        /**
         * A run finished. True = a request arrived during it,
         * caller must rerun once (gate stays "running").
         */
        @Synchronized
        fun finish(): Boolean {
            if (dirty) {
                dirty = false
                return true
            }
            running = false
            return false
        }

        /** Executor rejected / service lost: back to idle. */
        @Synchronized
        fun reset() {
            running = false
            dirty = false
        }
    }
}
