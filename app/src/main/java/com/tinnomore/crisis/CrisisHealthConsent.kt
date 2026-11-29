package com.tinnomore.crisis

import android.content.Context

/** Device health permissions are app-wide; consent belongs to just one local patient at a time. */
internal class CrisisHealthConsent(context: Context) {
    private val prefs=context.getSharedPreferences("crisis_health_consent",Context.MODE_PRIVATE)
    fun enabled(pid: Long)=pid>0 && prefs.getLong("patient_id",0)==pid
    fun setEnabled(pid: Long,enabled: Boolean) {
        require(pid>0)
        if(enabled) prefs.edit().putLong("patient_id",pid).apply()
        else if(this.enabled(pid)) prefs.edit().remove("patient_id").apply()
    }
}
