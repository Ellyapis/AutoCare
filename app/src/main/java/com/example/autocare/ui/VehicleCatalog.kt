package com.example.autocare.ui

internal object VehicleCatalog {
    private val modelsByBrand = mapOf(
        "Acura" to "ILX|Integra|MDX|RDX|TL|TLX|ZDX",
        "Audi" to "80|100|A1|A2|A3|A4|A5|A6|A7|A8|Q2|Q3|Q4 e-tron|Q5|Q7|Q8|TT|R8|e-tron",
        "BMW" to "1 Series|2 Series|3 Series|4 Series|5 Series|6 Series|7 Series|8 Series|X1|X2|X3|X4|X5|X6|X7|XM|Z3|Z4|i3|i4|i5|i7|iX|iX1|iX3",
        "Belgee" to "X50|X70",
        "BYD" to "Atto 3|Dolphin|Han|Seal|Song Plus|Tang|Yuan Plus",
        "Changan" to "Alsvin|CS35 Plus|CS55 Plus|CS75 Plus|Eado|Hunter Plus|Lamore|UNI-K|UNI-T|UNI-V",
        "Chery" to "Amulet|Arrizo 8|Bonus|Fora|Indis|Tiggo|Tiggo 2|Tiggo 3|Tiggo 4|Tiggo 4 Pro|Tiggo 7 Pro|Tiggo 7 Pro Max|Tiggo 8|Tiggo 8 Pro|Tiggo 8 Pro Max|Tiggo 9|Very",
        "Chevrolet" to "Aveo|Camaro|Captiva|Cobalt|Corvette|Cruze|Epica|Lacetti|Lanos|Malibu|Niva|Orlando|Spark|Tahoe|Trailblazer",
        "Citroen" to "Berlingo|C1|C2|C3|C3 Aircross|C4|C4 Picasso|C5|C5 Aircross|Jumper|Jumpy|SpaceTourer",
        "Daewoo" to "Espero|Gentra|Lanos|Matiz|Nexia",
        "Datsun" to "mi-DO|on-DO",
        "Exeed" to "LX|RX|TXL|VX",
        "Ford" to "EcoSport|Explorer|Fiesta|Focus|Fusion|Galaxy|Kuga|Mondeo|Mustang|Ranger|S-Max|Tourneo Connect|Transit",
        "Geely" to "Atlas|Atlas Pro|Coolray|Emgrand|Emgrand EC7|Emgrand X7|GC6|MK|Monjaro|Okavango|Tugella",
        "Haval" to "Dargo|F7|F7x|H2|H5|H6|H7|H9|Jolion|M6",
        "Honda" to "Accord|Civic|CR-V|Crosstour|Fit|Freed|HR-V|Insight|Jazz|Odyssey|Pilot|Stepwgn|Vezel",
        "Hyundai" to "Accent|Creta|Elantra|Getz|Grand Starex|i20|i30|i40|ix35|Palisade|Santa Fe|Solaris|Sonata|Staria|Terracan|Tucson|Venue",
        "Infiniti" to "EX|FX|G|Q30|Q50|Q60|Q70|QX50|QX55|QX56|QX60|QX70|QX80",
        "Jaguar" to "E-Pace|F-Pace|F-Type|I-Pace|XE|XF|XJ",
        "Jetour" to "Dashing|T2|X50|X70 Plus|X90 Plus",
        "Kia" to "Carnival|Ceed|Cerato|K5|Mohave|Optima|Picanto|Rio|Seltos|Sorento|Soul|Sportage|Stinger|Venga",
        "LADA" to "2101|2102|2103|2104|2105|2106|2107|2108|2109|21099|2110|2111|2112|2113|2114|2115|2121|Granta|Kalina|Largus|Niva Legend|Niva Travel|Priora|Vesta|XRAY",
        "Land Rover" to "Defender|Discovery|Discovery Sport|Freelander|Range Rover|Range Rover Evoque|Range Rover Sport|Range Rover Velar",
        "Lexus" to "CT|ES|GS|GX|IS|LC|LM|LS|LX|NX|RC|RX|UX",
        "Mazda" to "2|3|5|6|323|626|CX-3|CX-30|CX-5|CX-50|CX-60|CX-7|CX-9|CX-90|Demio|MX-5",
        "Mercedes-Benz" to "A-Class|B-Class|C-Class|CLA|CLS|E-Class|G-Class|GL|GLA|GLB|GLC|GLE|GLK|GLS|ML|S-Class|SL|Sprinter|V-Class|Vito",
        "Mitsubishi" to "ASX|Carisma|Colt|Delica|Eclipse Cross|Galant|L200|Lancer|Outlander|Pajero|Pajero Sport",
        "Nissan" to "Almera|Ariya|Juke|Leaf|Maxima|Micra|Murano|Note|Pathfinder|Patrol|Primera|Qashqai|Serena|Teana|Terrano|Tiida|X-Trail",
        "Omoda" to "C5|S5",
        "Opel" to "Antara|Astra|Combo|Corsa|Crossland|Insignia|Meriva|Mokka|Vectra|Zafira",
        "Peugeot" to "206|207|208|307|308|408|508|2008|3008|4007|4008|5008|Boxer|Expert|Partner|Traveller",
        "Porsche" to "718 Boxster|718 Cayman|911|Cayenne|Macan|Panamera|Taycan",
        "Renault" to "Arkana|Clio|Dokker|Duster|Fluence|Kangoo|Kaptur|Koleos|Laguna|Logan|Megane|Sandero|Scenic|Symbol",
        "Skoda" to "Fabia|Kamiq|Karoq|Kodiaq|Octavia|Rapid|Roomster|Scala|Superb|Yeti",
        "Subaru" to "Ascent|BRZ|Forester|Impreza|Legacy|Levorg|Outback|Tribeca|WRX|XV",
        "Suzuki" to "Grand Vitara|Ignis|Jimny|SX4|Swift|Vitara",
        "Tank" to "300|400|500|700",
        "Tesla" to "Model 3|Model S|Model X|Model Y|Cybertruck|Roadster",
        "Toyota" to "Alphard|Auris|Avensis|C-HR|Camry|Celica|Corolla|Corolla Cross|Crown|Fortuner|Harrier|Highlander|Hilux|Land Cruiser|Land Cruiser Prado|Mark II|Noah|Prius|RAV4|Supra|Vitz|Yaris",
        "Volkswagen" to "Amarok|Arteon|Caddy|Caravelle|Golf|ID.3|ID.4|Jetta|Multivan|Passat|Polo|Taos|Teramont|Tiguan|Touareg|Touran|Transporter",
        "Volvo" to "C30|C40|S40|S60|S80|S90|V40|V60|V70|V90|XC40|XC60|XC70|XC90",
        "Zeekr" to "001|007|009|X",
        "ГАЗ" to "24|3102|3110|31105|Газель|Газель NEXT|Соболь",
        "Москвич" to "3|3е|6|8|408|412|2140|2141",
        "УАЗ" to "3151|469|Буханка|Патриот|Пикап|Профи|Хантер",
    ).mapValues { (_, models) -> models.split('|') }

    val brands = modelsByBrand.keys.sorted()

    fun models(brand: String): List<String> = modelsByBrand[brand].orEmpty()

}
