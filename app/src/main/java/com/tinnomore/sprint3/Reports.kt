package com.tinnomore.sprint3

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import com.tinnomore.data.SessionManager
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.*
import com.tinnomore.data.remote.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ReportPeriod(val from: LocalDate, val through: LocalDate) {
    init { require(!through.isBefore(from)) { "La fecha final debe ser igual o posterior a la inicial." } }
    fun contains(timestamp: Long, zone: ZoneId = ZoneId.systemDefault()) = Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate().let { !it.isBefore(from) && !it.isAfter(through) }
}
data class PatientReport(val user: User, val period: ReportPeriod, val source: String, val symptoms: List<SymptomEntry>)
object ReportFiles {
    suspend fun saved(context:Context,userId:Long):List<File> = withContext(Dispatchers.IO) {
        require(SessionManager(context).savedUserId.first()==userId) { "Tu sesión cambió. Vuelve a ingresar." }
        File(context.filesDir,"reports/$userId").listFiles()?.filter {it.isFile && it.extension in listOf("pdf","csv")}
            ?.sortedByDescending {it.lastModified()}.orEmpty()
    }
    fun label(file:File):String = file.nameWithoutExtension.replace(Regex("-[0-9a-fA-F]{8}-[0-9a-fA-F-]{27}$"),"") + " · " + file.extension.uppercase()
    fun csvCell(value: String): String {
        val guarded = if(value.trimStart().firstOrNull() in listOf('=', '+', '-', '@', '\t', '\r')) "'"+value else value
        return "\""+guarded.replace("\"","\"\"")+"\""
    }
    fun csv(report: PatientReport): String = buildString {
        append('\uFEFF')
        appendLine("nombre,rut,origen,fecha,intensidad,duracion_minutos,impacto_sueno,impacto_concentracion")
        report.symptoms.forEach { row -> appendLine(listOf(report.user.name,report.user.rut,report.source,
            Instant.ofEpochMilli(row.timestamp).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
            row.intensity.toString(),row.durationMinutes?.toString().orEmpty(),row.sleepImpact?.toString().orEmpty(),row.concentrationImpact?.toString().orEmpty()).joinToString(",",transform=::csvCell)) }
    }
    internal fun hasNetwork(context:Context):Boolean {
        val manager=context.getSystemService(android.net.ConnectivityManager::class.java)
        return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)==true
    }
    suspend fun load(context: Context, user: User, period: ReportPeriod,
        api: ApiRuntime? = ApiRuntime.instance, db:AppDatabase = AppDatabase.getDatabase(context),
        online:Boolean = hasNetwork(context)): PatientReport {
        require(SessionManager(context).savedUserId.first()==user.id) { "Tu sesión cambió. Vuelve a ingresar." }
        val (source, records) = try {
            if(!online) throw IOException("Device offline")
            checkNotNull(api) { "La API no está inicializada." }
            val session=api.active(); require(session.localId==user.id)
            "Servidor" to api.client.pages("api/v1/pacientes/${session.remoteId}/sintomas",session.token).map {
                RecordCodec.decode("sintomas",it,user.id) as SymptomEntry
            }
        } catch(e: ApiException) { throw e }
        catch(e: IOException) {
            "Este teléfono (sin conexión)" to db.symptomDao().getSymptomsForPatient(user.id).first()
        }
        require(SessionManager(context).savedUserId.first()==user.id) { "Tu sesión cambió. Vuelve a ingresar." }
        val filtered = records.filter { period.contains(it.timestamp) }.sortedBy { it.timestamp }
        require(filtered.isNotEmpty()) { "No existen registros suficientes en el período indicado" }
        return PatientReport(user,period,source,filtered)
    }
    suspend fun create(context: Context, report: PatientReport, pdf: Boolean): File = withContext(Dispatchers.IO) {
        require(SessionManager(context).savedUserId.first()==report.user.id) { "Tu sesión cambió. Vuelve a ingresar." }
        val dir=File(context.filesDir,"reports/${report.user.id}").apply { mkdirs() }
        val output=File(dir,"TinNoMore-${report.period.from}-${report.period.through}-${java.util.UUID.randomUUID()}.${if(pdf)"pdf" else "csv"}")
        val temporary=File(dir,output.name+".tmp")
        try {
            if(pdf) writePdf(temporary,report) else temporary.writeText(csv(report),Charsets.UTF_8)
            require(SessionManager(context).savedUserId.first()==report.user.id) { "Tu sesión cambió. Vuelve a ingresar." }
            check(temporary.renameTo(output)) { "No se pudo conservar el archivo generado." }
            output
        } catch(e: Exception) { temporary.delete(); output.delete(); throw e }
    }
    private fun writePdf(output: File, report: PatientReport) {
        val doc=PdfDocument()
        try {
            val ink=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.rgb(25,55,74);textSize=12f }
            var number=0
            var page: PdfDocument.Page?=null
            var y=0f
            fun next() {
                page?.let { doc.finishPage(it) }
                number++
                page=doc.startPage(PdfDocument.PageInfo.Builder(595,842,number).create())
                val c=page!!.canvas
                ink.typeface=Typeface.DEFAULT_BOLD;ink.textSize=20f;c.drawText("TinNoMore · Reporte de síntomas",40f,55f,ink)
                ink.typeface=Typeface.DEFAULT;ink.textSize=12f
                // Names are wrapped instead of silently clipping long identities.
                var line=""; var nameY=80f
                report.user.name.split(' ').forEach { word ->
                    if(ink.measureText("$line $word")>505 && line.isNotBlank()) {c.drawText(line,40f,nameY,ink);nameY+=16;line=word} else line=if(line.isBlank())word else "$line $word"
                }
                c.drawText(line,40f,nameY,ink)
                c.drawText("RUT: ${report.user.rut}",40f,nameY+19,ink)
                c.drawText("${report.period.from} a ${report.period.through} · ${report.source}",40f,nameY+38,ink)
                ink.textSize=9f;c.drawText("Página $number · Generado ${LocalDate.now()} · Registro orientativo",40f,815f,ink)
                y=nameY+66
            }
            next()
            val c=page!!.canvas
            ink.textSize=14f;c.drawText("Evolución de intensidad (0–10)",40f,y,ink);y+=22
            val top=y; val height=150f; val left=65f; val width=475f
            ink.textSize=10f
            for(v in listOf(0,5,10)) {val yy=top+height*(1-v/10f);ink.color=Color.LTGRAY;c.drawLine(left,yy,left+width,yy,ink);ink.color=Color.DKGRAY;c.drawText(v.toString(),40f,yy+4,ink)}
            val groups=report.symptoms.groupBy { Instant.ofEpochMilli(it.timestamp).atZone(ZoneId.systemDefault()).toLocalDate() }.toSortedMap()
            val days=java.time.temporal.ChronoUnit.DAYS.between(report.period.from,report.period.through).coerceAtLeast(1)
            var previous: Pair<LocalDate,PointF>?=null
            ink.color=Color.rgb(0,105,92);ink.strokeWidth=2f
            for((day,rows) in groups) {
                val point=PointF(left+java.time.temporal.ChronoUnit.DAYS.between(report.period.from,day).toFloat()/days*width,top+height*(1-rows.map{it.intensity}.average().toFloat()/10))
                previous?.takeIf{it.first.plusDays(1)==day}?.let {c.drawLine(it.second.x,it.second.y,point.x,point.y,ink)}
                c.drawCircle(point.x,point.y,3.5f,ink);previous=day to point
            }
            y=top+height+20;ink.textSize=9f;ink.color=Color.DKGRAY
            c.drawText(report.period.from.toString(),left,y,ink);c.drawText(report.period.through.toString(),left+width-65,y,ink)
            y+=19;c.drawText("Promedios diarios; los días sin registros quedan vacíos.",40f,y,ink);y+=30
            val fmt=DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm")
            fun header(){
                ink.textSize=10f;ink.typeface=Typeface.DEFAULT_BOLD
                listOf(40f,203f,288f,395f,464f).zip(listOf("Fecha y hora","Intensidad","Duración (min)","Sueño","Concentración")).forEach{(x,label)->page!!.canvas.drawText(label,x,y,ink)}
                ink.typeface=Typeface.DEFAULT;y+=22
            }
            header()
            for(row in report.symptoms) {
                if(y>770){next();header()}
                val canvas=page!!.canvas;ink.textSize=10f
                val values=listOf(Instant.ofEpochMilli(row.timestamp).atZone(ZoneId.systemDefault()).format(fmt),row.intensity.toString(),row.durationMinutes?.toString()?:"—",row.sleepImpact?.toString()?:"—",row.concentrationImpact?.toString()?:"—")
                listOf(40f,203f,288f,395f,464f).zip(values).forEach{(x,text)->canvas.drawText(text,x,y,ink)};y+=20
            }
            page?.let{doc.finishPage(it)}
            output.outputStream().use{doc.writeTo(it)}
        } finally { doc.close() }
    }
}
