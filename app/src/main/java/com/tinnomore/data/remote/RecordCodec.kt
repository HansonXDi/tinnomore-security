package com.tinnomore.data.remote

import com.google.gson.JsonObject
import com.tinnomore.data.db.entity.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.roundToInt

/** Wire fields match the published OpenAPI. Missing clinical values are never replaced with zero. */
object RecordCodec {
    val resources = listOf("sintomas", "terapias", "perfiles-sonido", "audiometrias", "tratamientos")
    val keys = mapOf("sintomas" to "sintoma_id", "terapias" to "sesion_id", "perfiles-sonido" to "perfil_id",
        "audiometrias" to "audiometria_id", "tratamientos" to "tratamiento_id")
    private fun instant(value: Long) = Instant.ofEpochMilli(value).toString()
    private fun score(value: Int?): Int {
        require(value != null && value in 0..10) { "Completa los impactos entre 0 y 10 para sincronizar." }
        return value
    }
    fun encode(value: Any): JsonObject = when (value) {
        is SymptomEntry -> {
            require(value.durationMinutes != null && value.durationMinutes >= 0) { "Completa la duración del síntoma para sincronizar." }
            json("intensidad" to score(value.intensity), "duracion_minutos" to value.durationMinutes,
                "impacto_sueño" to score(value.sleepImpact), "impacto_concentracion" to score(value.concentrationImpact),
                "registrado" to instant(value.timestamp))
        }
        is TherapySession -> {
            require(value.notchFrequency in 250..12000 && value.intensityDb.isFinite() && value.intensityDb in -40f..0f)
            require(value.durationSeconds >= 0)
            // The API has integer minutes and dB. Preserve the original seconds/float locally.
            json("frecuencia_hz" to value.notchFrequency, "intensidad" to value.intensityDb.roundToInt(),
                "duracion_minutos" to value.durationSeconds / 60, "iniciado" to instant(value.timestamp))
        }
        is TherapyProfile -> {
            require(value.notchFrequency in 250..12000 && value.widthOctaves.isFinite() && value.widthOctaves in 0.1f..3f)
            require(value.name.length in 1..32 && value.iconKey.length in 1..32) { "El nombre y el ícono del perfil admiten hasta 32 caracteres." }
            json("frecuencia_hz" to value.notchFrequency, "octava" to value.widthOctaves, "nombre" to value.name, "icono" to value.iconKey)
        }
        is AudiometryProfile -> {
            val data = value.channelData.ifBlank { if (value.affectedEar == "LEFT") value.leftChannelData else value.rightChannelData }
            val thresholds = data.split(',').mapNotNull { pair -> pair.split(':').takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim().toIntOrNull() } }.toMap()
            require(value.affectedEar in listOf("LEFT", "RIGHT")) { "Selecciona el oído de la audiometría." }
            json("fecha" to instant(value.timestamp), "oido" to if (value.affectedEar == "LEFT") "izquierdo" else "derecho").apply {
                listOf("250" to "250", "500" to "500", "1000" to "1k", "2000" to "2k", "4000" to "4k", "8000" to "8k").forEach { (local, remote) ->
                    val threshold = thresholds[local]
                    require(threshold != null && threshold in -10..120) { "La audiometría necesita seis umbrales entre -10 y 120." }
                    addProperty(remote, threshold)
                }
            }
        }
        is MedicationEntry -> {
            require(value.name.length in 1..32 && !value.dose.isNullOrBlank() && value.dose.length <= 16 &&
                !value.frequency.isNullOrBlank() && value.frequency.length <= 32 && (value.notes?.length ?: 0) <= 64) {
                "Completa dosis y frecuencia. Límites: nombre 32, dosis 16, frecuencia 32 y observación 64 caracteres."
            }
            val start = Instant.ofEpochMilli(value.timestamp).atOffset(ZoneOffset.UTC).toLocalDate()
            value.endDate?.let { require(!LocalDate.parse(it).isBefore(start)) { "El fin del tratamiento no puede ser anterior al inicio." } }
            json("nombre_medicamento" to value.name, "dosis" to value.dose, "frecuencia_dosis" to value.frequency,
                "observacion" to value.notes.orEmpty(), "fecha_inicio" to start, "fecha_fin" to value.endDate)
        }
        else -> error("Unknown record type")
    }

    fun id(value: Any): Long = when (value) {
        is SymptomEntry -> value.id; is TherapySession -> value.id; is TherapyProfile -> value.id
        is AudiometryProfile -> value.id; is MedicationEntry -> value.id; else -> error("Unknown record type")
    }
    private fun time(o: JsonObject, key: String) = Instant.parse(o[key].asString).toEpochMilli()
    fun decode(resource: String, o: JsonObject, pid: Long, id: Long = 0, existing: Any? = null): Any = when (resource) {
        "sintomas" -> SymptomEntry(id, pid, time(o,"registrado"), o["intensidad"].asInt, o["duracion_minutos"].asInt,
            o["impacto_sueño"].asInt, o["impacto_concentracion"].asInt)
        "terapias" -> (existing as? TherapySession)?.let { old -> old.copy(timestamp=time(o,"iniciado"), notchFrequency=o["frecuencia_hz"].asInt,
            intensityDb=if(old.intensityDb.roundToInt()==o["intensidad"].asInt) old.intensityDb else o["intensidad"].asFloat,
            durationSeconds=if(old.durationSeconds/60==o["duracion_minutos"].asInt) old.durationSeconds else
                (o["duracion_minutos"].asLong*60).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) }
            ?: TherapySession(id,pid,time(o,"iniciado"),o["frecuencia_hz"].asInt,o["intensidad"].asFloat,
                (o["duracion_minutos"].asLong * 60).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        "perfiles-sonido" -> (existing as? TherapyProfile ?: TherapyProfile(id,pid,"","","#008577",4000)).copy(
            name=o["nombre"].asString,iconKey=o["icono"].asString,notchFrequency=o["frecuencia_hz"].asInt,widthOctaves=o["octava"].asFloat)
        "audiometrias" -> {
            val ear = if (o["oido"].asString == "izquierdo") "LEFT" else "RIGHT"
            val channel = listOf("250" to "250", "500" to "500", "1000" to "1k", "2000" to "2k", "4000" to "4k", "8000" to "8k")
                .joinToString(",") { (local,remote) -> "$local:${o[remote].asInt}" }
            (existing as? AudiometryProfile ?: AudiometryProfile(id,pid)).copy(timestamp=time(o,"fecha"),affectedEar=ear,channelData=channel,
                leftChannelData=if(ear=="LEFT") channel else "",rightChannelData=if(ear=="RIGHT") channel else "")
        }
        "tratamientos" -> MedicationEntry(id,pid,(existing as? MedicationEntry)?.timestamp?.takeIf {
            Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate().toString()==o["fecha_inicio"].asString
        } ?: LocalDate.parse(o["fecha_inicio"].asString).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
            o["nombre_medicamento"].asString,o["dosis"].asString,o["observacion"].asString,o["frecuencia_dosis"].asString,
            o["fecha_fin"]?.takeUnless { it.isJsonNull }?.asString)
        else -> error("Unknown resource")
    }
}
