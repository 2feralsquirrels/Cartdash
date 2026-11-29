package com.cartdash.gps

/** Parsed content of the NMEA 0183 sentences the speedometer uses. */
sealed interface NmeaSentence {
    /** RMC: recommended minimum. [valid] = status 'A'. Speed in knots. */
    data class Rmc(val valid: Boolean, val lat: Double?, val lon: Double?, val speedKnots: Double?, val course: Double?, val utcTime: String) : NmeaSentence
    /** VTG: course and speed over ground. */
    data class Vtg(val speedKnots: Double?, val speedKmh: Double?, val valid: Boolean) : NmeaSentence
    /** GGA: fix data. fixQuality 0 = no fix. */
    data class Gga(val fixQuality: Int, val satellites: Int, val hdop: Double?, val altitudeM: Double?, val lat: Double?, val lon: Double?) : NmeaSentence
    /** GSV: satellites in view (total for this constellation). */
    data class Gsv(val talker: String, val inView: Int) : NmeaSentence
}

object Nmea {
    /** Validates the checksum and parses supported sentences. Returns null for anything else. */
    fun parse(line: String): NmeaSentence? {
        val start = line.indexOf('$')
        if (start < 0) return null
        val body0 = line.substring(start + 1)
        val star = body0.lastIndexOf('*')
        val body = if (star >= 0) {
            val given = body0.substring(star + 1).take(2).toIntOrNull(16) ?: return null
            val b = body0.substring(0, star)
            var sum = 0
            for (ch in b) sum = sum xor ch.code
            if (sum != given) return null
            b
        } else body0
        val f = body.split(',')
        if (f.isEmpty() || f[0].length < 5) return null
        val talker = f[0].substring(0, 2)
        return when (f[0].substring(2)) {
            "RMC" -> NmeaSentence.Rmc(
                valid = f.getOrNull(2) == "A" && f.getOrNull(12) != "N",
                lat = coord(f.getOrNull(3), f.getOrNull(4)),
                lon = coord(f.getOrNull(5), f.getOrNull(6)),
                speedKnots = f.getOrNull(7)?.toDoubleOrNull(),
                course = f.getOrNull(8)?.toDoubleOrNull(),
                utcTime = f.getOrNull(1) ?: "",
            )
            "VTG" -> {
                // NMEA 2.3+: $GPVTG,course,T,course,M,knots,N,kmh,K,mode
                val mode = f.getOrNull(9)?.firstOrNull()
                NmeaSentence.Vtg(f.getOrNull(5)?.toDoubleOrNull(), f.getOrNull(7)?.toDoubleOrNull(), mode == null || mode != 'N')
            }
            "GGA" -> NmeaSentence.Gga(
                fixQuality = f.getOrNull(6)?.toIntOrNull() ?: 0,
                satellites = f.getOrNull(7)?.toIntOrNull() ?: 0,
                hdop = f.getOrNull(8)?.toDoubleOrNull(),
                altitudeM = f.getOrNull(9)?.toDoubleOrNull(),
                lat = coord(f.getOrNull(2), f.getOrNull(3)),
                lon = coord(f.getOrNull(4), f.getOrNull(5)),
            )
            "GSV" -> NmeaSentence.Gsv(talker, f.getOrNull(3)?.toIntOrNull() ?: 0)
            else -> null
        }
    }

    /** ddmm.mmmm + hemisphere -> signed decimal degrees. */
    private fun coord(v: String?, hemi: String?): Double? {
        if (v.isNullOrEmpty() || hemi.isNullOrEmpty()) return null
        val d = v.toDoubleOrNull() ?: return null
        val deg = (d / 100).toInt()
        val result = deg + (d - deg * 100) / 60.0
        return if (hemi == "S" || hemi == "W") -result else result
    }

    const val KNOTS_TO_MPH = 1.150779
    const val KMH_TO_MPH = 0.621371

    /** Great-circle distance in meters. */
    fun haversineM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371008.8
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = Math.sin(dLat / 2).let { it * it } +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2).let { it * it }
        return 2 * r * Math.asin(Math.sqrt(a.coerceIn(0.0, 1.0)))
    }
}
