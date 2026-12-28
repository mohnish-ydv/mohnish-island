package com.mohnish.island;

/** Finger-count changes from the shell touch watcher.
 *  Count only — never coordinates. */
oneway interface ITouchCallback {
    void onFingerCount(int count);
}
