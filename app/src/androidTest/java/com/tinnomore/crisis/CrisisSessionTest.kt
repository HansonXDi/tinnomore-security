package com.tinnomore.crisis

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tinnomore.data.remote.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CrisisSessionTest {
    @Test fun crisisUsesLoginIdentityAcrossRestartsWithoutAnonymousEnrollment() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        check(context.packageName.endsWith(".apiqa"))
        val api=ApiRuntime.initialize(context)
        val id=999999L
        val remote="33333333-3333-4333-8333-333333333333"
        api.credentials.save(ApiSession(id,remote,"account-token",System.currentTimeMillis()+60000,api.client.baseUrl))
        var requests=0
        val transport:(String,String,JSONObject,String?)->JSONObject={ _,endpoint,body,token ->
            assertEquals("sync",endpoint)
            assertEquals(remote,body.getString("patient_id"))
            assertEquals("account-token",token)
            requests++
            JSONObject()
        }
        try {
            repeat(2) { CrisisSessionClient(context,transport).post(id,"sync",JSONObject()) }
            assertEquals(2,requests)
            try { CrisisSessionClient(context,transport).post(id+1,"sync",JSONObject()); fail() }
            catch(_: IllegalArgumentException) { }
            api.credentials.clear()
            try { CrisisSessionClient(context,transport).post(id,"sync",JSONObject()); fail() }
            catch(e: ApiException) { assertEquals(401,e.status) }
            assertEquals(2,requests)
        } finally { api.credentials.clear() }
    }
}
