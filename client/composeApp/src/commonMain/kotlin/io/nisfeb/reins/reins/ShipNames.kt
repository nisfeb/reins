package io.nisfeb.reins.reins

/**
 * A ship name short enough for a title or row label. A comet
 * (`~a-b-c-d--e-f-g-h`) becomes `~a--h`; galaxies, stars, planets and
 * moons are already short and stay as they are.
 */
fun shortShip(ship: String): String {
    if (!ship.contains("--")) return ship
    val first = ship.substringBefore('-')
    val last = ship.substringAfterLast('-')
    return "$first--$last"
}
