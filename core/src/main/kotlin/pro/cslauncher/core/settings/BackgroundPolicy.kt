package pro.cslauncher.core.settings

/** A temporary launcher-owned activity (editor/picker) is not a request to close the game. */
enum class BackgroundAction { NONE, KEEP, CLOSE }
fun backgroundAction(finishing: Boolean, changingConfiguration: Boolean, childFlow: Boolean, keep: Boolean): BackgroundAction =
    if (finishing || changingConfiguration || childFlow) BackgroundAction.NONE
    else if (keep) BackgroundAction.KEEP else BackgroundAction.CLOSE
