package com.mohnish.island;

import com.mohnish.island.ITouchCallback;

interface IShellService {
    String exec(String command) = 1;
    // Transaction ids 2 and 3 retired in v4.2.43 (shell torch
    // strength, orphaned). Never reuse them: explicit ids keep
    // callControl/startTouchWatch/stopTouchWatch stable.
    String callControl(String action) = 4;
    String startTouchWatch(ITouchCallback callback) = 5;
    void stopTouchWatch() = 6;
    void destroy() = 16777114;
}
