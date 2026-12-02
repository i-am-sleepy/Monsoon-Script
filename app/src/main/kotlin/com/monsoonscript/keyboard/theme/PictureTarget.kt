package com.monsoonscript.keyboard.theme

/**
 * The three looks of a theme's background picture (L10 step 2c, D115): each has its own blur and its own placement (portrait / landscape).
 *  - [KEYS]: the main keyboard (and, with the edges option, the bar at the bottom while it shows).
 *  - [SECONDARY]: the full emoji and clipboard panels that replace the keys.
 *  - [SMALL]: the small windows: the search bar of those panels, the voice typing window, the password panel.
 */
enum class PictureTarget { KEYS, SECONDARY, SMALL }
