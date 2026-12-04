package com.reel.phone.ui.sources

import com.journeyapps.barcodescanner.CaptureActivity

/**
 * Portrait-locked QR scanner activity (overrides ZXing's default landscape CaptureActivity).
 */
class PortraitCaptureActivity : CaptureActivity()
