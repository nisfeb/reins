package io.nisfeb.reins.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

// Material glyphs, drawn from their path data: the icons artifact is a
// large dependency for a handful of shapes.

private fun glyph(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.Black))
        .build()

/** Material's attach_file: a paperclip. */
val PaperclipGlyph: ImageVector = glyph("Paperclip",
    "M16.5,6v11.5c0,2.21 -1.79,4 -4,4s-4,-1.79 -4,-4V5c0,-1.38 1.12,-2.5 2.5,-2.5s2.5,1.12 2.5,2.5v10.5" +
        "c0,0.55 -0.45,1 -1,1s-1,-0.45 -1,-1V6H10v9.5c0,1.38 1.12,2.5 2.5,2.5s2.5,-1.12 2.5,-2.5V5" +
        "c0,-2.21 -1.79,-4 -4,-4S7,2.79 7,5v12.5c0,3.04 2.46,5.5 5.5,5.5s5.5,-2.46 5.5,-5.5V6h-1.5z")

/** Material's eyeglasses. */
val GlassesGlyph: ImageVector = glyph("Glasses",
    "M17.5,10.5c-1.6,0 -2.99,0.86 -3.71,2.14c-0.5,-0.42 -1.13,-0.64 -1.79,-0.64s-1.29,0.22 -1.79,0.64" +
        "C9.49,11.36 8.1,10.5 6.5,10.5C4.01,10.5 2,12.51 2,15s2.01,4.5 4.5,4.5c2.37,0 4.29,-1.83 4.47,-4.15" +
        "c0.3,-0.22 0.66,-0.35 1.03,-0.35s0.73,0.13 1.03,0.35c0.18,2.32 2.1,4.15 4.47,4.15" +
        "c2.49,0 4.5,-2.01 4.5,-4.5S19.99,10.5 17.5,10.5zM6.5,18C4.84,18 3.5,16.66 3.5,15s1.34,-3 3,-3s3,1.34 3,3S8.16,18 6.5,18z" +
        "M17.5,18c-1.66,0 -3,-1.34 -3,-3s1.34,-3 3,-3s3,1.34 3,3S19.16,18 17.5,18z" +
        "M22,6.5L20.5,5l-3,3h-11l-3,-3L2,6.5l3.5,3.5h13L22,6.5z")

/** Material's send: a paper plane arrow. */
val SendGlyph: ImageVector = glyph("Send", "M2.01,21L23,12 2.01,3 2,10l15,2 -15,2z")

/** Material's mic: a microphone. */
val MicGlyph: ImageVector = glyph("Mic",
    "M12,14c1.66,0 2.99,-1.34 2.99,-3L15,5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3z" +
        "M17.3,11c0,3 -2.54,5.1 -5.3,5.1S6.7,14 6.7,11H5c0,3.41 2.72,6.23 6,6.72V21h2v-3.28" +
        "c3.28,-0.48 6,-3.3 6,-6.72h-1.7z")

/** Material's volume_up: a speaker with sound waves. */
val SpeakerGlyph: ImageVector = glyph("Speaker",
    "M3,9v6h4l5,5V4L7,9H3zM16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 2.5,-2.25 2.5,-4.02z" +
        "M14,3.23v2.06c2.89,0.86 5,3.54 5,6.71s-2.11,5.85 -5,6.71v2.06c4.01,-0.91 7,-4.49 7,-8.77s-2.99,-7.86 -7,-8.77z")

/** Material's stop: a square. */
val StopGlyph: ImageVector = glyph("Stop", "M6,6h12v12H6z")

/** Material's add: a plus. */
val PlusGlyph: ImageVector = glyph("Plus", "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z")

/** Material's close: an x. */
val CloseGlyph: ImageVector = glyph("Close",
    "M19,6.41L17.59,5 12,10.59 6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 12,13.41 17.59,19 19,17.59 13.41,12z")

/** Material's more_vert: three stacked dots. */
val MoreVertGlyph: ImageVector = glyph("MoreVert",
    "M12,8c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM12,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z" +
        "M12,16c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z")

/** Material's more_horiz: three dots in a row. */
val MoreHorizGlyph: ImageVector = glyph("MoreHoriz",
    "M6,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM18,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z" +
        "M12,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z")

/** A frame split into two side by side: the next pane opens to the right. */
val SplitRightGlyph: ImageVector = glyph("SplitRight", "M3,4h18v16H3zM5,6v12h6V6zM13,6v12h6V6z")

/** A frame split into two stacked: the next pane opens below. */
val SplitDownGlyph: ImageVector = glyph("SplitDown", "M3,4h18v16H3zM5,6v5h14V6zM5,13v5h14v-5z")

/** Material's menu: three bars. */
val MenuGlyph: ImageVector = glyph("Menu", "M3,18h18v-2H3v2zM3,13h18v-2H3v2zM3,6v2h18V6H3z")

/** Material's checklist: two ticked rows. */
val ChecklistGlyph: ImageVector = glyph("Checklist",
    "M22,7h-9v2h9V7zM22,15h-9v2h9V15zM5.54,11L2,7.46l1.41,-1.41l2.12,2.12l4.24,-4.24l1.41,1.41L5.54,11z" +
        "M5.54,19L2,15.46l1.41,-1.41l2.12,2.12l4.24,-4.24l1.41,1.41L5.54,19z")

/** Material's schedule: a clock face. */
val ScheduleGlyph: ImageVector = glyph("Schedule",
    "M11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2zM12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8 8,3.58 8,8 -3.58,8 -8,8z" +
        "M12.5,7H11v6l5.25,3.15 0.75,-1.23 -4.5,-2.67z")

/** Material's refresh: a circular arrow. */
val RefreshGlyph: ImageVector = glyph("Refresh",
    "M17.65,6.35C16.2,4.9 14.21,4 12,4c-4.42,0 -7.99,3.58 -7.99,8s3.57,8 7.99,8c3.73,0 6.84,-2.55 7.73,-6" +
        "h-2.08c-0.82,2.33 -3.04,4 -5.65,4 -3.31,0 -6,-2.69 -6,-6s2.69,-6 6,-6c1.66,0 3.14,0.69 4.22,1.78" +
        "L13,11h7V4l-2.35,2.35z")

/** Material's settings: a gear. */
val SettingsGlyph: ImageVector = glyph("Settings",
    "M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94c0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58" +
        "c0.18,-0.14 0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96" +
        "c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94L14.4,2.81c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84" +
        "c-0.24,0 -0.43,0.17 -0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29L5.24,5.33" +
        "c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58" +
        "C4.84,11.36 4.8,11.69 4.8,12s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61" +
        "l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54" +
        "c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41l0.36,-2.54" +
        "c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32" +
        "c0.12,-0.22 0.07,-0.47 -0.12,-0.61L19.14,12.94z" +
        "M12,15.6c-1.98,0 -3.6,-1.62 -3.6,-3.6s1.62,-3.6 3.6,-3.6s3.6,1.62 3.6,3.6S13.98,15.6 12,15.6z")

/** Material's search: a magnifier. */
val SearchGlyph: ImageVector = glyph("Search",
    "M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16" +
        "c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5" +
        "S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z")

/** Material's bar_chart: three vertical bars of rising height. */
val BarChartGlyph: ImageVector = glyph("BarChart",
    "M5,9.2h3V19H5V9.2zM10.6,5h2.8v14h-2.8V5zM16.2,13H19v6h-2.8V13z")

/** Material's upgrade: an up arrow over a bar. */
val UpgradeGlyph: ImageVector = glyph("Upgrade", "M16,18v2H8v-2H16zM11,7.99V16h2V7.99h3L12,4L8,7.99H11z")

/** Material's star (filled): a bookmarked session. */
val StarGlyph: ImageVector = glyph("Star",
    "M12,17.27L18.18,21l-1.64,-7.03L22,9.24l-7.19,-0.61L12,2 9.19,8.63 2,9.24l5.46,4.73L5.82,21z")

/** Material's star_border (outlined): bookmark this session. */
val StarOutlineGlyph: ImageVector = glyph("StarOutline",
    "M22,9.24l-7.19,-0.62L12,2 9.19,8.63 2,9.24l5.46,4.73L5.82,21 12,17.27 18.18,21l-1.63,-7.03L22,9.24z" +
        "M12,15.4l-3.76,2.27 1,-4.28 -3.32,-2.88 4.38,-0.38L12,6.1l1.71,4.04 4.38,0.38 -3.32,2.88 1,4.28L12,15.4z")

/** A speech bubble: the sessions. */
val ChatGlyph: ImageVector = glyph("Chat",
    "M20,2H4C2.9,2 2,2.9 2,4v18l4,-4h14c1.1,0 2,-0.9 2,-2V4C22,2.9 21.1,2 20,2zM20,16H5.17L4,17.17V4h16V16z")

/** Three columns: the board. */
val BoardGlyph: ImageVector = glyph("Board",
    "M4,4h4.5v16H4zM9.75,4h4.5v11h-4.5zM15.5,4H20v7h-4.5z")

/** Two stacked servers: the machines. */
val MachinesGlyph: ImageVector = glyph("Machines",
    "M20,13H4c-0.55,0 -1,0.45 -1,1v6c0,0.55 0.45,1 1,1h16c0.55,0 1,-0.45 1,-1v-6C21,13.45 20.55,13 20,13zM19,19H5v-4h14V19z" +
        "M20,3H4C3.45,3 3,3.45 3,4v6c0,0.55 0.45,1 1,1h16c0.55,0 1,-0.45 1,-1V4C21,3.45 20.55,3 20,3zM19,9H5V5h14V9z" +
        "M6.5,6h2v2h-2zM6.5,16h2v2h-2z")

/** Material's filter_list: three shortening lines. */
val FilterGlyph: ImageVector = glyph("Filter", "M10,18h4v-2h-4V18zM3,6v2h18V6H3zM6,13h12v-2H6V13z")

/** A window with its left part marked off: the sidebar. */
val SidebarGlyph: ImageVector = glyph("Sidebar",
    "M20,4H4C2.9,4 2,4.9 2,6v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V6C22,4.9 21.1,4 20,4zM8,18H4V6h4V18zM20,18H10V6h10V18z")

/** Material's chevron_right. */
val ChevronRightGlyph: ImageVector = glyph("ChevronRight", "M10,6L8.59,7.41 13.17,12l-4.58,4.59L10,18l6,-6z")

/** Material's expand_more: a chevron down. */
val ChevronDownGlyph: ImageVector = glyph("ChevronDown", "M16.59,8.59L12,13.17 7.41,8.59 6,10l6,6 6,-6z")

/** Material's brightness_5: a sun, for the look. */
val LookGlyph: ImageVector = glyph("Look",
    "M12,7c-2.76,0 -5,2.24 -5,5s2.24,5 5,5 5,-2.24 5,-5 -2.24,-5 -5,-5zM12,15.2c-1.77,0 -3.2,-1.43 -3.2,-3.2s1.43,-3.2 3.2,-3.2 3.2,1.43 3.2,3.2 -1.43,3.2 -3.2,3.2z" +
        "M11,1h2v3h-2zM11,20h2v3h-2zM1,11h3v2H1zM20,11h3v2h-3zM4.22,5.64l1.42,-1.42 2.12,2.12 -1.42,1.42zM16.24,17.66l1.42,-1.42 2.12,2.12 -1.42,1.42zM4.22,18.36l2.12,-2.12 1.42,1.42 -2.12,2.12zM16.24,6.34l2.12,-2.12 1.42,1.42 -2.12,2.12z")

/** Material's title: a capital T, for the text size. */
val TextGlyph: ImageVector = glyph("Text", "M5,5v2.5h5.75V19h2.5V7.5H19V5z")

/** Material's keyboard. */
val KeyboardGlyph: ImageVector = glyph("Keyboard",
    "M20,5L4,5C2.9,5 2,5.9 2,7v10c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2L22,7C22,5.9 21.1,5 20,5zM20,17H4V7h16V17z" +
        "M5.5,9h2v2h-2zM8.7,9h2v2h-2zM11.9,9h2v2h-2zM15.1,9h3.4v2h-3.4zM8,13.5h8v2H8z")

/** Material's notifications_none: a bell. */
val BellGlyph: ImageVector = glyph("Bell",
    "M12,22c1.1,0 2,-0.9 2,-2h-4c0,1.1 0.9,2 2,2zM18,16v-5c0,-3.07 -1.63,-5.64 -4.5,-6.32V4c0,-0.83 -0.67,-1.5 -1.5,-1.5s-1.5,0.67 -1.5,1.5v0.68C7.64,5.36 6,7.92 6,11v5l-2,2v1h16v-1L18,16zM16,17H8v-6c0,-2.48 1.51,-4.5 4,-4.5s4,2.02 4,4.5V17z")

/** Material's link: two joined links. */
val LinkGlyph: ImageVector = glyph("Link",
    "M3.9,12c0,-1.71 1.39,-3.1 3.1,-3.1h4V7H7c-2.76,0 -5,2.24 -5,5s2.24,5 5,5h4v-1.9H7c-1.71,0 -3.1,-1.39 -3.1,-3.1zM8,13h8v-2H8v2zM17,7h-4v1.9h4c1.71,0 3.1,1.39 3.1,3.1s-1.39,3.1 -3.1,3.1h-4V17h4c2.76,0 5,-2.24 5,-5s-2.24,-5 -5,-5z")

/** Material's outlined_flag. */
val FlagGlyph: ImageVector = glyph("Flag", "M14,6l-1,-2H5v17h2v-7h5l1,2h7V6H14zM18,14h-4l-1,-2H7V6h5l1,2h5V14z")

/** A box with a lid: the backups. */
val ArchiveGlyph: ImageVector = glyph("Archive",
    "M3,4v5h1v11h16V9h1V4H3zM5,6h14v1H5V6zM18,18H6V9h12V18zM9,11h6v2H9z")

/** Material's info outline. */
val InfoGlyph: ImageVector = glyph("Info",
    "M11,7h2v2h-2zM11,11h2v6h-2zM12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM12,20c-4.41,0 -8,-3.59 -8,-8s3.59,-8 8,-8 8,3.59 8,8 -3.59,8 -8,8z")

/** Material's arrow_upward: send. */
val UpGlyph: ImageVector = glyph("Up", "M4,12l1.41,1.41L11,7.83V20h2V7.83l5.58,5.59L20,12l-8,-8L4,12z")

/** Material's arrow_forward: on to another agent or machine. */
val ForwardGlyph: ImageVector = glyph("Forward", "M12,4l-1.41,1.41L16.17,11H4v2h12.17l-5.58,5.59L12,20l8,-8z")

/** Material's person: an account. */
val PersonGlyph: ImageVector = glyph("Person",
    "M12,12c2.21,0 4,-1.79 4,-4s-1.79,-4 -4,-4s-4,1.79 -4,4s1.79,4 4,4zM12,14c-2.67,0 -8,1.34 -8,4v2h16v-2c0,-2.66 -5.33,-4 -8,-4z")

/** Material's share. */
val ShareGlyph: ImageVector = glyph("Share",
    "M18,16.08c-0.76,0 -1.44,0.3 -1.96,0.77L8.91,12.7c0.05,-0.23 0.09,-0.46 0.09,-0.7s-0.04,-0.47 -0.09,-0.7l7.05,-4.11" +
        "c0.54,0.5 1.25,0.81 2.04,0.81c1.66,0 3,-1.34 3,-3s-1.34,-3 -3,-3s-3,1.34 -3,3c0,0.24 0.04,0.47 0.09,0.7L8.04,9.81" +
        "C7.5,9.31 6.79,9 6,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3c0.79,0 1.5,-0.31 2.04,-0.81l7.12,4.16c-0.05,0.21 -0.08,0.43 -0.08,0.65" +
        "c0,1.61 1.31,2.92 2.92,2.92s2.92,-1.31 2.92,-2.92S19.61,16.08 18,16.08z")

/** Material's visibility: a review. */
val EyeGlyph: ImageVector = glyph("Eye",
    "M12,4.5C7,4.5 2.73,7.61 1,12c1.73,4.39 6,7.5 11,7.5s9.27,-3.11 11,-7.5c-1.73,-4.39 -6,-7.5 -11,-7.5zM12,17c-2.76,0 -5,-2.24 -5,-5" +
        "s2.24,-5 5,-5s5,2.24 5,5s-2.24,5 -5,5zM12,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3s3,-1.34 3,-3s-1.34,-3 -3,-3z")

/** Material's edit pencil. */
val PencilGlyph: ImageVector = glyph("Pencil",
    "M3,17.25V21h3.75L17.81,9.94l-3.75,-3.75L3,17.25zM20.71,7.04c0.39,-0.39 0.39,-1.02 0,-1.41l-2.34,-2.34c-0.39,-0.39 -1.02,-0.39 -1.41,0" +
        "l-1.83,1.83 3.75,3.75 1.83,-1.83z")

/** Material's check: a tick. */
val CheckGlyph: ImageVector = glyph("Check", "M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z")
