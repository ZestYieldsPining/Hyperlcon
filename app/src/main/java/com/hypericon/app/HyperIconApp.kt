package com.hypericon.app

import android.app.Application

/**
 * Minimal Application subclass.
 *
 * Strictly performs no background initialization, no shell warm-up, and no scheduled work
 * to comply with the zero-background-power red line in docs/SPEC.md.
 */
class HyperIconApp : Application()
