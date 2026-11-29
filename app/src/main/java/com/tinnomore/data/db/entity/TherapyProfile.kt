package com.tinnomore.data.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Perfil de terapia guardado por el paciente (HU-22): un nombre + ícono +
 * color a elección, junto a la frecuencia central que tenía configurada al
 * momento de guardarlo. Sirve para volver a activar rápidamente esa
 * configuración desde el apartado de perfiles.
 */
@Entity(tableName = "therapy_profiles")
data class TherapyProfile(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val patientId: Long,
    val name: String,
    val iconKey: String,       // clave del ícono elegido (ver ProfileIcons)
    val colorHex: String,      // color elegido en formato "#RRGGBB"
    val notchFrequency: Int,   // fc guardada en el perfil
    val widthOctaves: Float = 1f,  // ancho del notch guardado en el perfil
    val intensityDb: Float = -6f,  // intensidad guardada en el perfil
    val noiseType: String = "PINK", // PINK | WHITE | BROWN
    val createdAt: Long = System.currentTimeMillis()
)
