package app.caboose.folders

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The time zones that a place decides without doubt: an airport by its three letters, and a country with one time for all of it. A name of a
 * city is not enough, since many have a namesake elsewhere.
 */
object Zones {
    /** The zone, the countries that are all in it, and its airports. */
    private const val TABLE = """
Europe/London GB LHR LGW STN LTN LCY MAN BHX EDI GLA BRS NCL LPL BFS BHD ABZ SOU CWL INV EMA LBA EXT
Europe/Dublin IE DUB ORK SNN NOC KIR
Europe/Lisbon LIS OPO FAO
Atlantic/Madeira FNC PXO
Atlantic/Azores PDL TER HOR
Europe/Madrid MAD BCN AGP PMI VLC SVQ BIO ALC IBZ MAH SCQ SDR VGO OVD GRX REU ZAZ GRO XRY LCG
Atlantic/Canary LPA TFN TFS ACE FUE SPC
Europe/Paris FR CDG ORY BVA NCE LYS MRS TLS BOD NTE LIL SXB MPL BES BIQ AJA BIA RNS MLH
Europe/Berlin DE BER FRA MUC HAM DUS CGN STR HAJ NUE LEJ DRS BRE DTM FMO HHN FDH FKB FMM PAD SCN NRN
Europe/Vienna AT VIE GRZ LNZ SZG INN KLU
Europe/Zurich CH LI ZRH GVA BRN LUG BSL
Europe/Rome IT SM FCO CIA MXP LIN BGY VCE TSF BLQ NAP CTA PMO FLR PSA TRN BRI CAG OLB VRN GOA BDS SUF AHO TRS TPS
Europe/Amsterdam NL AMS RTM EIN GRQ MST
Europe/Brussels BE BRU CRL ANR LGG
Europe/Luxembourg LU LUX
Europe/Copenhagen DK CPH BLL AAL AAR
Europe/Oslo NO OSL BGO TRD SVG TOS BOO TRF AES
Europe/Stockholm SE ARN BMA GOT NYO MMX LLA VBY
Europe/Helsinki FI HEL RVN TMP OUL TKU KTT IVL
Atlantic/Reykjavik IS KEF RKV AEY
Europe/Warsaw PL WAW WMI KRK GDN WRO KTW POZ RZE SZZ LUZ
Europe/Prague CZ PRG BRQ OSR
Europe/Bratislava SK BTS KSC
Europe/Budapest HU BUD DEB
Europe/Ljubljana SI LJU
Europe/Zagreb HR ZAG SPU DBV ZAD PUY RJK
Europe/Belgrade RS BEG INI
Europe/Sarajevo BA SJJ
Europe/Podgorica ME TGD TIV
Europe/Skopje MK SKP
Europe/Tirane AL TIA
Europe/Athens GR ATH SKG HER RHO CFU CHQ KGS JMK JTR ZTH
Europe/Sofia BG SOF VAR BOJ
Europe/Bucharest RO OTP CLJ TSR IAS SBZ
Europe/Istanbul TR IST SAW AYT ESB ADB DLM BJV
Europe/Vilnius LT VNO KUN
Europe/Riga LV RIX
Europe/Tallinn EE TLL
Europe/Malta MT MLA
Europe/Monaco MC
Asia/Nicosia LCA PFO
Africa/Casablanca MA CMN RAK AGA FEZ TNG RBA
Africa/Tunis TN TUN DJE MIR NBE
Africa/Cairo EG CAI HRG SSH LXR RMF
Africa/Johannesburg ZA JNB CPT DUR
Africa/Nairobi KE NBO MBA
Africa/Dar_es_Salaam TZ DAR ZNZ JRO
Africa/Addis_Ababa ET ADD
Africa/Lagos NG LOS ABV
Africa/Accra GH ACC
Indian/Mauritius MU MRU
Indian/Mahe SC SEZ
Atlantic/Cape_Verde CV SID RAI BVC
Asia/Dubai AE DXB AUH DWC SHJ
Asia/Qatar QA DOH
Asia/Bahrain BH BAH
Asia/Kuwait KW KWI
Asia/Muscat OM MCT
Asia/Riyadh SA RUH JED DMM
Asia/Jerusalem IL TLV
Asia/Amman JO AMM
Asia/Beirut LB BEY
Asia/Kolkata IN DEL BOM BLR MAA CCU HYD COK GOI AMD PNQ TRV
Asia/Colombo LK CMB
Asia/Kathmandu NP KTM
Indian/Maldives MV MLE
Asia/Dhaka BD DAC
Asia/Karachi PK KHI LHE ISB
Asia/Singapore SG SIN
Asia/Kuala_Lumpur MY KUL PEN LGK BKI KCH
Asia/Bangkok TH BKK DMK HKT CNX USM KBV
Asia/Ho_Chi_Minh VN SGN HAN DAD
Asia/Phnom_Penh KH PNH
Asia/Jakarta CGK
Asia/Makassar DPS
Asia/Manila PH MNL CEB
Asia/Hong_Kong HK HKG
Asia/Macau MO MFM
Asia/Shanghai PEK PKX PVG SHA CAN SZX CTU CKG XIY HGH
Asia/Taipei TW TPE TSA KHH
Asia/Tokyo JP NRT HND KIX ITM NGO CTS FUK OKA KMJ SDJ HIJ
Asia/Seoul KR ICN GMP PUS CJU
Australia/Sydney SYD CBR
Australia/Melbourne MEL AVV
Australia/Brisbane BNE OOL CNS
Australia/Perth PER
Australia/Adelaide ADL
Australia/Darwin DRW
Australia/Hobart HBA LST
Pacific/Auckland AKL CHC WLG ZQN DUD
Pacific/Fiji FJ NAN SUV
Pacific/Tahiti PPT
Pacific/Honolulu HNL OGG KOA LIH
Pacific/Apia WS APW
Pacific/Rarotonga CK RAR
America/New_York JFK LGA EWR BOS PHL IAD DCA BWI ATL MIA FLL MCO TPA RSW CLT RDU PIT BUF ROC SYR ALB PVD BDL CLE CMH CVG SAV JAX RIC ORF PBI PWM BTV
America/Detroit DTW
America/Chicago ORD MDW DFW DAL IAH HOU AUS SAT MSP MSY STL MCI MKE BNA MEM OMA DSM OKC TUL MSN
America/Denver DEN SLC ABQ COS
America/Boise BOI
America/Phoenix PHX TUS
America/Los_Angeles LAX SFO SJC OAK SAN SEA PDX LAS SMF BUR SNA ONT PSP RNO LGB
America/Anchorage ANC FAI
America/Toronto YYZ YTZ YUL YOW YQB YHM
America/Halifax YHZ
America/St_Johns YYT
America/Winnipeg YWG
America/Edmonton YYC YEG
America/Vancouver YVR YYJ
America/Mexico_City MEX GDL MTY NLU
America/Cancun CUN
America/Havana CU HAV VRA
America/Jamaica JM KIN MBJ
America/Santo_Domingo DO PUJ SDQ
America/Puerto_Rico PR SJU
America/Nassau BS NAS
America/Barbados BB BGI
America/Panama PA PTY
America/Costa_Rica CR SJO LIR
America/Guatemala GT GUA
America/Bogota CO BOG MDE CTG
America/Lima PE LIM CUZ
America/Guayaquil UIO GYE
America/Santiago SCL
America/Argentina/Buenos_Aires EZE AEP
America/Montevideo UY MVD
America/Sao_Paulo GRU CGH GIG SDU BSB CNF CWB POA FLN
America/Bahia SSA
America/Recife REC
America/Fortaleza FOR
"""
    private val byKey: Map<String, String> by lazy { TABLE.trim().lines().flatMap { l -> l.split(' ').let { w -> w.drop(1).map { it to w[0] } } }.toMap() }

    /** The zone of an airport. Blank when it is not known. */
    fun airport(code: String): String = if (code.length == 3) byKey[code].orEmpty() else ""
    /** The zone of a country that has only one, by its two letters. */
    fun country(code: String): String = if (code.length == 2) byKey[code.uppercase()].orEmpty() else ""

    /** The zone of a point in the country [code], also where islands far out at sea have their own time. Blank where only a line on land parts two zones. */
    fun at(code: String, p: app.caboose.place.Spot): String = country(code).ifEmpty {
        when (code.uppercase()) {
            "PT" -> if (p.lon > -12) "Europe/Lisbon" else if (p.lon > -20) "Atlantic/Madeira" else "Atlantic/Azores"
            "ES" -> if (p.lat < 30) "Atlantic/Canary" else "Europe/Madrid"
            "NZ" -> if (p.lon < 0) "Pacific/Chatham" else "Pacific/Auckland"
            "EC" -> if (p.lon < -85) "Pacific/Galapagos" else "America/Guayaquil"
            else -> ""
        }
    }

    fun of(zone: String): ZoneId? = if (zone.isEmpty()) null else runCatching { ZoneId.of(zone) }.getOrNull()

    /** "Lisbon time", "UTC+01:00", or "local time" when the zone is not known. */
    fun shown(zone: String): String = when (val z = of(zone)) { null -> "local time"; is ZoneOffset -> if (z == ZoneOffset.UTC) "UTC" else "UTC$z"; else -> z.id.substringAfterLast('/').replace('_', ' ') + " time" }

    /** Minutes from [a] to [b], each by the clocks of its own place. Null where a zone is not known. */
    fun minutes(a: LocalDateTime, from: String, b: LocalDateTime, to: String): Long? {
        val x = of(from) ?: return null; val y = of(to) ?: return null
        return java.time.Duration.between(a.atZone(x), b.atZone(y)).toMinutes()
    }

    /** False for a time that the clocks of [zone] jump over, when summer time begins. */
    fun real(t: LocalDateTime, zone: String) = of(zone)?.rules?.getValidOffsets(t)?.isNotEmpty() ?: true

    private val inside = Regex("\\(([A-Z]{3})\\)|(?:^|\\s)([A-Z]{3})$")
    /** An airport as it stands in a text, such as "Lisbon (LIS)", "LIS" or "Lisbon LIS". Three letters that are no airport stay a part of the name. */
    fun spot(text: String): Spot {
        val t = text.trim(); val m = inside.find(t); val code = m?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }.orEmpty()
        if (m == null || m.groupValues[1].isEmpty() && airport(code).isEmpty()) return Spot(name = t)
        return Spot(name = t.removeRange(m.range).trim(' ', ',', '-').ifEmpty { code }, code = code, zone = airport(code))
    }
}
