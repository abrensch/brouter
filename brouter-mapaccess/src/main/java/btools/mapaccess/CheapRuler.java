package btools.mapaccess;

/**
 * Cheap-Ruler Java implementation: fast approximations for distances and angles
 * on the integer micro-degree coordinates used throughout this package.
 * See
 * https://blog.mapbox.com/fast-geodesic-approximations-with-cheap-ruler-106f229ad016
 * for more details.
 * <p>
 * Original code for the distance part is at https://github.com/mapbox/cheap-ruler under ISC license.
 */
public final class CheapRuler {

  // Conversion constants
  /** Factor to convert integer micro-degrees to degrees. */
  public final static double ILATLNG_TO_LATLNG = 1e-6;
  /** Number of meters per kilometer. */
  public final static int KILOMETERS_TO_METERS = 1000;
  /** Factor to convert degrees to radians. */
  public final static double DEG_TO_RAD = Math.PI / 180.;

  // Cosine lookup table for 0..90 degrees in steps of 0.1 degree.
  private static final int STEPS_PER_DEGREE = 10;
  private static final double[] COS_TABLE = new double[90 * STEPS_PER_DEGREE + 1];

  // Scale cache constants
  private final static int SCALE_CACHE_LENGTH = 1800;
  private final static int SCALE_CACHE_INCREMENT = 100000;
  // SCALE_CACHE_LENGTH cached values between 0 and COS_CACHE_MAX_DEGREES degrees.
  private final static double[][] SCALE_CACHE = new double[SCALE_CACHE_LENGTH][];

  // Build the scale and angle-cosine caches.
  static {
    for (int i = 0; i < SCALE_CACHE_LENGTH; i++) {
      SCALE_CACHE[i] = calcKxKyFromILat(i * SCALE_CACHE_INCREMENT + SCALE_CACHE_INCREMENT / 2);
    }
    for (int i = 0; i < COS_TABLE.length; i++) {
      COS_TABLE[i] = Math.cos(Math.toRadians((double) i / STEPS_PER_DEGREE));
    }
    COS_TABLE[COS_TABLE.length - 1] = 0.; // exact zero at 90 degrees
  }

  private static double[] calcKxKyFromILat(int ilat) {
    double lat = DEG_TO_RAD * (ilat * ILATLNG_TO_LATLNG - 90);
    double cos = Math.cos(lat);
    double cos2 = 2 * cos * cos - 1;
    double cos3 = 2 * cos * cos2 - cos;
    double cos4 = 2 * cos * cos3 - cos2;
    double cos5 = 2 * cos * cos4 - cos3;

    // Multipliers for converting integer longitude and latitude into distance
    // (http://1.usa.gov/1Wb1bv7)
    double[] kxky = new double[2];
    kxky[0] = (111.41513 * cos - 0.09455 * cos3 + 0.00012 * cos5) * ILATLNG_TO_LATLNG * KILOMETERS_TO_METERS;
    kxky[1] = (111.13209 - 0.56605 * cos2 + 0.0012 * cos4) * ILATLNG_TO_LATLNG * KILOMETERS_TO_METERS;
    return kxky;
  }

  /**
   * Calculate the integer-microdegree-&gt;meter scales for given integer latitude
   *
   * @param ilat integer latitude, this is (latitude + 90) * 1e6
   * @return [lon-&gt;meter,lat-&gt;meter]
   */
  public static double[] getLonLatToMeterScales(int ilat) {
    return SCALE_CACHE[ilat / SCALE_CACHE_INCREMENT];
  }

  /**
   * Compute the distance (in meters) between two points represented by their
   * (integer) latitude and longitude.
   *
   * @param ilon1 Integer longitude for the start point. this is (longitude in degrees + 180) * 1e6.
   * @param ilat1 Integer latitude for the start point, this is (latitude + 90) * 1e6.
   * @param ilon2 Integer longitude for the end point, this is (longitude + 180) * 1e6.
   * @param ilat2 Integer latitude for the end point, this is (latitude + 90) * 1e6.
   * @return The distance between the two points, in meters.
   * <p>
   * Note:
   * Integer longitude is ((longitude in degrees) + 180) * 1e6.
   * Integer latitude is ((latitude in degrees) + 90) * 1e6.
   */
  public static double distance(int ilon1, int ilat1, int ilon2, int ilat2) {
    double[] kxky = getLonLatToMeterScales((ilat1 + ilat2) >> 1);
    double dlon = (ilon1 - ilon2) * kxky[0];
    double dlat = (ilat1 - ilat2) * kxky[1];
    return Math.sqrt(dlat * dlat + dlon * dlon); // in m
  }

  /**
   * Cosine of an angle given in degrees (any value), using linear
   * interpolation in a table for 0..90 degrees, mirrored for the rest.
   *
   * @param angle the angle in degrees
   * @return the (approximated) cosine of the angle
   */
  public static double cosinus(double angle) {
    double a = Math.abs(angle) % 360.;
    if (a > 180.) {
      a = 360. - a;
    }
    boolean negate = a > 90.;
    if (negate) {
      a = 180. - a;
    }
    double pos = a * STEPS_PER_DEGREE;
    int i = (int) pos;
    if (i >= COS_TABLE.length - 1) {
      i = COS_TABLE.length - 2;
    }
    double frac = pos - i;
    double c = COS_TABLE[i] + frac * (COS_TABLE[i + 1] - COS_TABLE[i]);
    return negate ? -c : c;
  }

  /**
   * Calculate the signed angle defined by three points (the change of direction
   * when travelling from point 0 via point 1 to point 2).
   * All coordinates are integer micro-degrees, with the offsets as described for
   * {@link #distance(int, int, int, int)}.
   *
   * @param lon0 integer longitude of the first point
   * @param lat0 integer latitude of the first point
   * @param lon1 integer longitude of the middle point
   * @param lat1 integer latitude of the middle point
   * @param lon2 integer longitude of the last point
   * @param lat2 integer latitude of the last point
   * @return the angle in degrees in the range -180..180 (positive = right turn),
   * or 0 if two of the points coincide
   */
  public static double calcAngle(int lon0, int lat0, int lon1, int lat1, int lon2, int lat2) {
    double[] lonlat2m = getLonLatToMeterScales(lat1);
    double lon2m = lonlat2m[0];
    double lat2m = lonlat2m[1];
    double dx10 = (lon1 - lon0) * lon2m;
    double dy10 = (lat1 - lat0) * lat2m;
    double dx21 = (lon2 - lon1) * lon2m;
    double dy21 = (lat2 - lat1) * lat2m;

    double dd = Math.sqrt((dx10 * dx10 + dy10 * dy10) * (dx21 * dx21 + dy21 * dy21));
    if (dd == 0.) {
      return 0.;
    }
    double sinp = (dy10 * dx21 - dx10 * dy21) / dd;
    double cosp = (dy10 * dy21 + dx10 * dx21) / dd;

    double offset = 0.;
    double s2 = sinp * sinp;
    if (s2 > 0.5) {
      if (sinp > 0.) {
        offset = 90.;
        sinp = -cosp;
      } else {
        offset = -90.;
        sinp = cosp;
      }
      s2 = cosp * cosp;
    } else if (cosp < 0.) {
      sinp = -sinp;
      offset = sinp > 0. ? -180. : 180.;
    }
    return offset + sinp * (57.4539 + s2 * (9.57565 + s2 * (4.30904 + s2 * 2.56491)));
  }
}
