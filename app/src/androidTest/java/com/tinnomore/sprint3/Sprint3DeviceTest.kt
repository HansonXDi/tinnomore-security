package com.tinnomore.sprint3

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import com.google.gson.JsonParser
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.*
import com.tinnomore.data.remote.*
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import okhttp3.mockwebserver.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.*
import kotlin.math.*

@RunWith(AndroidJUnit4::class)
class Sprint3DeviceTest {
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db:AppDatabase
    private lateinit var server:MockWebServer
    private lateinit var api:ApiRuntime
    private lateinit var user:User
    private val remote="11111111-1111-4111-8111-111111111111"
    private val period=ReportPeriod(LocalDate.parse("2026-10-01"),LocalDate.parse("2026-10-31"))
    private val evidence get()=File(context.getExternalFilesDir(null),"sprint3-evidence").apply{mkdirs()}
    @Before fun prepare()=runBlocking {
        check(context.packageName.endsWith(".apiqa"))
        WorkManager.getInstance(context).cancelAllWork().result.get()
        db=Room.inMemoryDatabaseBuilder(context,AppDatabase::class.java).build()
        server=MockWebServer();server.start()
        api=ApiRuntime(context,db,ApiClient(server.url("/").toString()),false)
        ApiRuntime.instance=api
        user=api.cacheUser(JsonParser.parseString("""{"userid":"$remote","nombre":"Paciente sintético Álvarez","rut":"12345678-5","correo":"qa@example.com","tipo":"paciente"}""").asJsonObject)
        api.credentials.save(ApiSession(user.id,remote,"synthetic",System.currentTimeMillis()+600000,api.client.baseUrl))
        api.sessionManager.saveSession(user.id)
    }
    @After fun finish()=runBlocking {api.credentials.clear();api.sessionManager.clearSession();ApiRuntime.instance=null;db.close();server.shutdown()}
    private fun local(intensity:Int=9)=SymptomEntry(patientId=user.id,timestamp=LocalDate.of(2026,10,17).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),intensity=intensity,durationMinutes=null,sleepImpact=null,concentrationImpact=null)
    private fun fileAsset(name:String):File=File(context.cacheDir,name).also { f -> InstrumentationRegistry.getInstrumentation().context.assets.open("sprint3/$name").use{input->f.outputStream().use{input.copyTo(it)}} }

    @Test fun onlineReportUsesServerAndOfflineUsesLocalEvenWithExpiredToken()=runBlocking {
        db.symptomDao().insert(local())
        server.enqueue(MockResponse().setBody("""[{"sintoma_id":"22222222-2222-4222-8222-222222222222","userid":"$remote","registrado":"2026-10-17T12:00:00Z","intensidad":3,"duracion_minutos":5,"impacto_sueño":2,"impacto_concentracion":1}]"""))
        val online=ReportFiles.load(context,user,period,api,db,true)
        assertEquals("Servidor",online.source);assertEquals(3,online.symptoms.single().intensity)
        api.credentials.save(api.current().copy(expiresAt=0))
        val offline=ReportFiles.load(context,user,period,api,db,false)
        assertEquals(9,offline.symptoms.single().intensity);assertTrue(offline.source.contains("sin conexión"))
        assertEquals(1,server.requestCount)
    }
    @Test fun exportDoesNotHideAccessDenialWithLocalData()=runBlocking {
        db.symptomDao().insert(local())
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"detail":"Forbidden"}"""))
        try {ReportFiles.load(context,user,period,api,db,true);fail("403 must remain visible")}catch(e:ApiException){assertEquals(403,e.status)}
    }
    @Test fun emptyRangeReportsExactWarning()=runBlocking {
        try {ReportFiles.load(context,user,period,api,db,false);fail("Empty period")}catch(e:IllegalArgumentException){assertEquals("No existen registros suficientes en el período indicado",e.message)}
    }
    @Test fun generatedPdfPaginatesAndCsvKeepsSpanishNames()=runBlocking {
        val report=PatientReport(user,period,"Este teléfono (sin conexión)",(0 until 85).map{local(it%11).copy(timestamp=local().timestamp+it*60000)})
        val file=ReportFiles.create(context,report,true)
        file.copyTo(File(evidence,"report.pdf"),true)
        PdfRenderer(ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY)).use{pdf->
            assertTrue(pdf.pageCount>=3)
            pdf.openPage(0).use{page->val bitmap=Bitmap.createBitmap(595,842,Bitmap.Config.ARGB_8888);bitmap.eraseColor(Color.WHITE);page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);File(evidence,"report.png").outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()}
        }
        assertTrue(ReportFiles.create(context,report,false).readText().contains("Álvarez"))
    }
    private fun amplitude(bytes:ByteArray,rate:Int,channels:Int,hz:Int,channel:Int):Double {
        val input=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var real=0.0;var imaginary=0.0;var count=0
        for(frame in rate/2 until min(bytes.size/(2*channels),rate*2)){
            val sample=input.getShort((frame*channels+channel)*2)/32768.0
            real+=sample*cos(2*PI*hz*frame/rate);imaginary+=sample*sin(2*PI*hz*frame/rate);count++
        }
        return 2*hypot(real,imaginary)/count
    }
    private suspend fun verifyAudio(name:String){
        val audio=CustomAudio.process(context,Uri.fromFile(fileAsset(name)),4000,1f){}
        assertEquals(2,audio.channels);assertTrue(audio.durationMs in 2950..3150)
        val bytes=audio.file.readBytes();assertEquals("RIFF",String(bytes,0,4));assertEquals("WAVE",String(bytes,8,4))
        val pcm=bytes.copyOfRange(44,bytes.size)
        val passing=amplitude(pcm,audio.rate,2,500,0)
        assertTrue("500 Hz must retain its original amplitude (~0.2): $passing",passing in 0.18..0.21)
        assertTrue("4 kHz must be attenuated",amplitude(pcm,audio.rate,2,4000,0)<passing*.02)
        assertTrue(amplitude(pcm,audio.rate,2,750,1) in 0.18..0.21)
        val saved=CustomAudio.save(context,user.id,audio);assertArrayEquals(bytes,saved.readBytes())
        saved.delete();audio.file.delete()
    }
    @Test fun wavNotchReallyFiltersDecodedSamplesAndSaves()=runBlocking {verifyAudio("tones.wav")}
    @Test fun mp3NotchReallyFiltersDecodedSamplesAndSaves()=runBlocking {verifyAudio("tones.mp3")}
    @Test fun unsupportedAudioHasUsefulError()=runBlocking {
        val file=File(context.cacheDir,"unrelated.txt").apply{writeText("not audio")}
        try{CustomAudio.process(context,Uri.fromFile(file),4000,1f){};fail("Invalid audio")}catch(e:IllegalArgumentException){assertTrue(e.message.orEmpty().contains("MP3"));assertTrue(e.message.orEmpty().contains("WAV"))}
    }
    private fun audiogram():Bitmap {
        val bitmap=Bitmap.createBitmap(1600,1000,Bitmap.Config.ARGB_8888);val c=Canvas(bitmap);c.drawColor(Color.WHITE)
        val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.BLACK;textSize=36f;textAlign=Paint.Align.CENTER;typeface=Typeface.DEFAULT_BOLD}
        AudiogramAxes.frequencies.forEachIndexed{i,hz->c.drawText(hz.toString(),200f+220*i,70f,p)}
        for(db in 0..110 step 10)c.drawText(db.toString(),115f,162f+6*db,p)
        p.color=Color.LTGRAY;p.strokeWidth=1f
        for(i in 0..5)c.drawLine(200f+220*i,150f,200f+220*i,810f,p)
        for(db in 0..110 step 10)c.drawLine(200f,150f+6*db,1300f,150f+6*db,p)
        p.strokeWidth=4f
        for((values,color) in listOf(listOf(20,25,30,50,60,40) to Color.BLUE,listOf(40,45,60,70,80,90) to Color.RED)){
            p.color=color
            values.forEachIndexed{i,db->val x=200f+220*i;val y=150f+6*db;c.drawCircle(x,y,6f,p);if(i>0)c.drawLine(x-220,150f+6*values[i-1],x,y,p)}
        }
        return bitmap
    }
    @Test fun realOcrReadsBothCurvesWithoutSavingThem()=runBlocking {
        val file=File(evidence,"synthetic-audiogram.png")
        audiogram().let{b->file.outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)};b.recycle()}
        for((ear,expected) in listOf("LEFT" to listOf(20,25,30,50,60,40),"RIGHT" to listOf(40,45,60,70,80,90))){
            val result=AudiogramImporter.read(context,Uri.fromFile(file),ear)
            expected.zip(result.values.values).forEach{(a,b)->assertTrue("$ear $a != $b",abs(a-b)<=3)}
        }
        assertNull(db.audiometryDao().getLatestForPatient(user.id))
    }
    @Test fun unrelatedImageIsRejected()=runBlocking {
        val file=File(context.cacheDir,"blank.png")
        Bitmap.createBitmap(800,600,Bitmap.Config.ARGB_8888).let{b->b.eraseColor(Color.WHITE);file.outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)};b.recycle()}
        try{AudiogramImporter.read(context,Uri.fromFile(file),"LEFT");fail("Unrelated image")}catch(e:IllegalArgumentException){assertTrue(e.message.orEmpty().contains("nítida"))}
    }
    @Test fun photoCropAndInvalidFormats()=runBlocking {
        val b=Bitmap.createBitmap(800,400,Bitmap.Config.ARGB_8888);val c=Canvas(b);c.drawColor(Color.BLUE);c.drawRect(400f,0f,800f,400f,Paint().apply{color=Color.RED})
        val crop=ProfilePhotos.crop(b,1f,1f,0f);assertEquals(512,crop.width);assertEquals(Color.RED,crop.getPixel(256,256));crop.recycle();b.recycle()
        val file=File(context.cacheDir,"bad-photo.txt").apply{writeText("not photo")}
        try{ProfilePhotos.load(context,Uri.fromFile(file));fail("Invalid photo")}catch(e:IllegalArgumentException){assertTrue(e.message.orEmpty().contains("JPEG"))}
    }
    private fun allowNotifications(){
        if(android.os.Build.VERSION.SDK_INT>=33) InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS").use{android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()}
    }
    @Test fun photoSaveUsesServerAcknowledgementAndUpdatesCache()=runBlocking {
        val bitmap=Bitmap.createBitmap(512,512,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.GREEN)}
        val buffer=java.io.ByteArrayOutputStream();bitmap.compress(Bitmap.CompressFormat.JPEG,85,buffer)
        val encoded=android.util.Base64.encodeToString(buffer.toByteArray(),android.util.Base64.NO_WRAP)
        server.enqueue(MockResponse().setBody("""{"userid":"$remote","version":"synthetic-version","image_base64":"$encoded","mime_type":"image/jpeg"}"""))
        val revision=ProfilePhotos.revision.value
        ProfilePhotos.save(context,user,bitmap)
        assertEquals(revision+1,ProfilePhotos.revision.value)
        assertEquals("PUT",server.takeRequest().method)
        assertArrayEquals(buffer.toByteArray(),File(context.filesDir,"avatars/$remote/$remote.jpg").readBytes())
        bitmap.recycle()
    }
    @Test fun deletePhotoClearsCacheOnlyAfterServerAcknowledgement()=runBlocking {
        val cache=File(context.filesDir,"avatars/$remote/$remote.jpg")
        cache.parentFile!!.mkdirs();cache.writeBytes(byteArrayOf(1,2,3))
        val revision=ProfilePhotos.revision.value
        server.enqueue(MockResponse().setResponseCode(405))
        try{ProfilePhotos.remove(context,user);fail("Old server must not pretend success")}catch(_:IllegalArgumentException){}
        assertTrue(cache.exists());assertEquals(revision,ProfilePhotos.revision.value)
        server.enqueue(MockResponse().setResponseCode(204))
        ProfilePhotos.remove(context,user)
        assertFalse(cache.exists());assertEquals(revision+1,ProfilePhotos.revision.value)
        repeat(2){val request=server.takeRequest();assertEquals("DELETE",request.method);assertEquals("/api/v1/users/me/photo",request.path)}
    }
    @Test fun remindersSkipCompletedDayAndKeepTheLatestCompletion()=runBlocking {
        allowNotifications()
        val manager=context.getSystemService(android.app.NotificationManager::class.java)
        TherapyReminders.store(context).edit().remove("completed_${user.id}").apply()
        try{
            TherapyReminders.configure(context,user.id,true,20,0)
            TherapyReminders.deliver(context,user.id)
            assertTrue(manager.activeNotifications.any{it.id==9103})
            TherapyReminders.completed(context,user.id)
            // Recovering an older checkpoint must never overwrite today's completion.
            TherapyReminders.completed(context,user.id,System.currentTimeMillis()-86400000)
            TherapyReminders.deliver(context,user.id)
            assertFalse(manager.activeNotifications.any{it.id==9103})
            api.sessionManager.clearSession()
            TherapyReminders.store(context).edit().remove("completed_${user.id}").apply()
            TherapyReminders.deliver(context,user.id)
            assertFalse(manager.activeNotifications.any{it.id==9103})
        }finally{TherapyReminders.configure(context,user.id,false,20,0)}
    }
    @Test fun connectionNotificationsUseConfirmedTransitionsWithoutRepeating()=runBlocking {
        allowNotifications()
        val manager=context.getSystemService(android.app.NotificationManager::class.java)
        val preferences=context.getSharedPreferences("connection_notifications_$remote",Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        fun response(state:String)=MockResponse().setBody("""[{"asignacion_id":"qa-link","paciente_id":"$remote","especialista_id":"qa-doctor","solicitado_por":"qa-doctor","estado":"$state"}]""")
        try{
            server.enqueue(response("pending"));ConnectionNotifications.sync(api,api.active())
            assertTrue(manager.activeNotifications.any{it.tag=="connection_${remote}_qa-link"})
            manager.cancel("connection_${remote}_qa-link",9120)
            server.enqueue(response("pending"));ConnectionNotifications.sync(api,api.active())
            assertFalse(manager.activeNotifications.any{it.tag=="connection_${remote}_qa-link"})
            server.enqueue(response("rejected"));ConnectionNotifications.sync(api,api.active())
            assertEquals("Solicitud rechazada",manager.activeNotifications.first{it.tag=="connection_${remote}_qa-link"}.notification.extras.getString("android.title"))
        }finally{manager.cancel("connection_${remote}_qa-link",9120);preferences.edit().clear().commit()}
    }
}
