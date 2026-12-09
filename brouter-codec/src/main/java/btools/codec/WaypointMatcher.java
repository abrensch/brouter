package btools.codec;

/**
 * a waypoint matcher gets way geometries
 * from the decoder to find the closest
 * matches to the waypoints
 */
public interface WaypointMatcher {
  boolean start(int ilonStart, int ilatStart, int ilonTarget, int ilatTarget, boolean useAsStartWay);

  void transferNode(int ilon, int ilat);

  void end();

  boolean hasMatch(int lon, int lat);

  /**
   * A reverse link starts in the cell being decoded. Its forward link, which holds the geometry,
   * is stored in the cell of the target node. Only start and target are known here, not the
   * geometry, so the matcher can use this only as a hint to get the neighbouring cell loaded.
   */
  default void reverseLink(int ilon, int ilat, int ilonTarget, int ilatTarget) {
  }
}
