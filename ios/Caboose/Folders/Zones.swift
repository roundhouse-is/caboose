import Foundation

/// The time zones that a place decides without doubt: an airport by its three letters, and a country with one time for all of it. A name of a
/// city is not enough, since many have a namesake elsewhere. The table is the one of the Android app.
nonisolated enum Zones {
    /// The zone, the countries that are all in it, and its airports.
    private static let table = """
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
    private static let byKey: [String: String] = {
        var out: [String: String] = [:]
        for l in table.split(separator: "\n") { let w = l.split(separator: " ").map(String.init); for k in w.dropFirst() { out[k] = w[0] } }
        return out
    }()

    /// The zone of an airport. Blank when it is not known.
    static func airport(_ code: String) -> String { code.count == 3 ? byKey[code] ?? "" : "" }
    /// The zone of a country that has only one, by its two letters.
    static func country(_ code: String) -> String { code.count == 2 ? byKey[code.uppercased()] ?? "" : "" }

    private static let offset = Finder(#"^([+-])(\d{2}):?(\d{2})$"#)
    /// A zone by its name, or an offset like +01:00 or Z. Nil for blank and for what is none.
    static func of(_ zone: String) -> TimeZone? {
        if zone.isEmpty { return nil }
        if zone == "Z" || zone == "UTC" { return .gmt }
        if let m = offset.groups(zone).first, let h = Int(m[2] ?? ""), let min = Int(m[3] ?? "") { return TimeZone(secondsFromGMT: (m[1] == "-" ? -1 : 1) * (h * 3_600 + min * 60)) }
        return zone.contains("/") ? TimeZone(identifier: zone) : nil
    }

    /// "Lisbon time", "UTC+01:00", or "local time" when the zone is not known.
    static func shown(_ zone: String) -> String {
        guard let z = of(zone) else { return "local time" }
        guard !zone.contains("/") else { return zone.split(separator: "/").last.map { $0.replacing("_", with: " ") + " time" } ?? "local time" }
        let s = z.secondsFromGMT()
        return s == 0 ? "UTC" : String(format: "UTC%@%02d:%02d", s < 0 ? "-" : "+", abs(s) / 3_600, abs(s) % 3_600 / 60)
    }

    /// Minutes from `a` to `b`, each by the clocks of its own place. Nil where a zone is not known.
    static func minutes(_ a: Moment, _ from: String, _ b: Moment, _ to: String) -> Int? {
        guard let x = of(from), let y = of(to) else { return nil }
        return Int(b.date(y).timeIntervalSince(a.date(x)) / 60)
    }

    /// False for a time that the clocks of `zone` jump over, when summer time begins.
    static func real(_ t: Moment, _ zone: String) -> Bool {
        guard let z = of(zone) else { return true }
        return Moment(t.date(z), z) == t
    }

    private static let inside = Finder(#"\(([A-Z]{3})\)|(?:^|\s)([A-Z]{3})$"#)
    /// An airport as it stands in a text, such as "Lisbon (LIS)", "LIS" or "Lisbon LIS". Three letters that are no airport stay a part of the name.
    static func spot(_ text: String) -> TripSpot {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let m = inside.all(in: t).first else { return TripSpot(name: t) }
        let code = m.groups[1] ?? m.groups[2] ?? ""
        if m.groups[1] == nil, airport(code).isEmpty { return TripSpot(name: t) }
        let rest = (t as NSString).replacingCharacters(in: m.at, with: "").trimmingCharacters(in: CharacterSet(charactersIn: " ,-"))
        return TripSpot(name: rest.isEmpty ? code : rest, code: code, zone: airport(code))
    }
}
