package io.github.dryearth.Nanaya.workspace.island

fun main() {
    val selection = MediaSelection<String>()
    check(!selection.visible("a", false, false))
    check(selection.visible("a", true, false))
    check(selection.visible("a", false, true))
    println("PASS: delayed metadata")

    selection.close("a", true)
    selection.observe("a", true)
    check(!selection.visible("a", true, true))
    selection.observe("b", false)
    check(!selection.visible("a", true, true))
    selection.observe("a", false)
    check(!selection.visible("a", false, true))
    selection.observe("a", true)
    check(selection.visible("a", true, true))
    check(selection.select(listOf("b", "a"), "b", 0) { it == "a" } == "a")
    println("PASS: close and replay while another player is selected")

    val tokens = listOf("b", "a", "c")
    check(selection.select(tokens, "a", 0) { true } == "a")
    check(selection.select(tokens, "b", -1) { true } == "c")
    check(selection.select(tokens, "c", 1) { true } == "b")
    check(selection.select(tokens, "gone", 0) { it == "c" } == "c")
    check(selection.select(emptyList(), "a", 0) { true } == null)
    println("PASS: reorder, swipe and removal")

    check(mediaPosition(1000, 100, 1100, 1.5f, 3000) == 2500L)
    check(mediaPosition(2000, 100, 1100, 2f, 3000) == 3000L)
    check(mediaPosition(2000, 0, 1100, 2f, 3000) == 2000L)
    check(mediaPosition(2000, 100, 1100, 0f, 3000) == 2000L)
    check(mediaPosition(-1, 100, 1100, 1f, 3000) == 0L)
    println("PASS: playback clock")
}
