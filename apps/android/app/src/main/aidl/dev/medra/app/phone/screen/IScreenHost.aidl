package dev.medra.app.phone.screen;

import android.os.Bundle;

// The screen service Shizuku runs with the shell's rights (ScreenHostService.kt). Every call answers with a Bundle: "error"
// when it failed, and what it gives back otherwise ("xml", "jpeg").
interface IScreenHost {
    // Shizuku's own number for ending a user service.
    void destroy() = 16777114;

    // The active window as a uiautomator-style XML dump, after at most idleTimeoutMillis waiting for idleMillis of quiet.
    Bundle dump(long idleMillis, long idleTimeoutMillis) = 1;

    // Runs `input` with these arguments, for at most timeoutMillis.
    Bundle input(in String[] args, long timeoutMillis) = 2;

    // Puts text into the editable element under (x, y) of the active window, replacing what it held.
    Bundle setText(int x, int y, String text) = 3;

    // A JPEG of the screen, no larger than maxSide on its longest side.
    Bundle shot(int maxSide, int quality) = 4;

    // The system's last snapshot of the recent task of each package, a JPEG no larger than maxSide, keyed by package
    // (TaskShots.kt), for the cards of Open apps.
    Bundle taskShots(in String[] packages, int maxSide, int quality) = 5;

    // Removes every recent task of these packages from the system's recents, as swiping its card away there does
    // (TaskShots.kt); "removed" is how many went.
    Bundle removeTasks(in String[] packages) = 6;
}
