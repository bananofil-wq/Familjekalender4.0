package se.familjekalender.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** One collection template can route both agenda entries and private reminders. */
class WidgetSalviaNavigation : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val privateInbox = intent.getBooleanExtra(WidgetQuickAddActivity.EXTRA_PRIVATE_INBOX, false)
        val destination = if (privateInbox) {
            Intent(this, WidgetQuickAddActivity::class.java).apply {
                putExtra(WidgetQuickAddActivity.EXTRA_PRIVATE_INBOX, true)
            }
        } else {
            Intent(this, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_OPEN_TAB, 0)
                intent.getStringExtra(MainActivity.EXTRA_OPEN_EVENT_ID)?.let {
                    putExtra(MainActivity.EXTRA_OPEN_EVENT_ID, it)
                }
            }
        }
        destination.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        startActivity(destination)
        finish()
    }
}
