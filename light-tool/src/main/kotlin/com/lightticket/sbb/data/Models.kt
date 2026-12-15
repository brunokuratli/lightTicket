package com.lightticket.sbb.data

/** A single train/bus leg of a connection, e.g. "IC1". */
data class Leg(val label: String)

/** A station from the autocomplete, with its unique id (e.g. "8503000"). */
data class Station(val id: String, val name: String)

/** A stop within a connection section (departure, arrival or intermediate stop). */
data class Stop(
    val name: String,
    val time: String,            // "HH:mm" (planned)
    val delay: Int,              // minutes, 0 if none
    val platform: String,        // live platform if known, else planned; may be empty
    val platformChanged: Boolean,
)

/** One part of a connection: a ride (train/bus/…) or a walk. */
data class Section(
    val walk: Boolean,
    val line: String,            // e.g. "IC1"; empty for a walk
    val direction: String,       // final destination of the vehicle, e.g. "Genève-Aéroport"
    val departure: Stop,
    val arrival: Stop,
    val passes: List<Stop>,      // intermediate stops (without departure and arrival)
    val walkMin: Int,            // minutes for a walk, 0 if unknown
)

/** A connection from A to B (result of a timetable search). */
data class Connection(
    val departure: String,   // "HH:mm"
    val arrival: String,     // "HH:mm"
    val depDelay: Int,       // minutes, 0 if none
    val platform: String,    // departure platform (live if known, else planned), may be empty
    val destination: String, // final station name
    val durationMin: Int,    // total minutes
    val transfers: Int,
    val legs: List<Leg>,
    val origin: String = "",     // first station name
    val sections: List<Section> = emptyList(),
    val platformChanged: Boolean = false, // live platform differs from the planned one
)

/** A departure row on a station board. */
data class Departure(
    val time: String,        // "HH:mm"
    val delay: Int,          // minutes, 0 if none
    val line: String,        // e.g. "IC8"
    val destination: String,
    val platform: String,
)

/** A locally stored ticket. The barcode itself lives as an image file. */
data class Ticket(
    val id: String,
    val title: String,
    val fromDate: String,    // "yyyy-MM-dd" or empty
    val toDate: String,
    val note: String,
    val imagePath: String,   // absolute path to the barcode image in filesDir
    val created: Long,
)
