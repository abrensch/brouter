package btools.mapaccess;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;


/**
 * the WaypointMatcher is feeded by the decoder with geoemtries of ways that are
 * already checked for allowed access according to the current routing profile
 * <p>
 * It matches these geometries against the list of waypoints to find the best
 * match for each waypoint
 */
public final class WaypointMatcher {

  private final List<MatchedWaypoint> waypoints;
  private final Set<Long> islandNodes;

  private final boolean update;

  private final Predicate<GraphNode> hollowTargetFilter;

  /**
   * Matching mode: the best match for each waypoint is searched and stored
   * in the {@link MatchedWaypoint}, using maxDistance as initial radius.
   *
   * @param waypoints          the waypoints to match
   * @param maxDistance        the maximum distance in meters between a waypoint and its match
   * @param islandNodes        ids of nodes forming islands, segments between them are ignored; may be null
   * @param hollowTargetFilter decides whether a decoded link to a hollow target (a node in a tile
   *                           not decoded yet) is matched; null to match all of them
   */
  public WaypointMatcher(List<MatchedWaypoint> waypoints, double maxDistance, Set<Long> islandNodes,
                         Predicate<GraphNode> hollowTargetFilter) {
    this(waypoints, islandNodes, true, hollowTargetFilter);
    for (MatchedWaypoint mwp : waypoints) {
      mwp.radius = maxDistance;
    }
  }

  private WaypointMatcher(List<MatchedWaypoint> waypoints, Set<Long> islandNodes, boolean update,
                          Predicate<GraphNode> hollowTargetFilter) {
    this.waypoints = waypoints;
    this.islandNodes = islandNodes;
    this.update = update;
    this.hollowTargetFilter = hollowTargetFilter;
  }

  /**
   * Creates a matcher that checks links against each waypoint's individual radius.
   *
   * @param waypoints points to check against; each must have its radius set
   */
  public static WaypointMatcher forChecking(List<MatchedWaypoint> waypoints) {
    return new WaypointMatcher(waypoints, null, false, null);
  }

  /**
   * Called by the decoder for each routable link of a decoded tile.
   * Every link is a straight line between its two nodes, so a link to a hollow
   * target (in a tile not decoded yet) is matched as well, as its geometry is fully known.
   * This way a link is found if at least one of its ends is in a decoded tile.
   * Links to hollow targets rejected by the hollow target filter are ignored.
   *
   * @param source the node of the decoded tile
   * @param target the other node of the link, may be hollow
   */
  void matchDecodedLink(GraphNode source, GraphNode target) {
    if (target.isHollow() && hollowTargetFilter != null && !hollowTargetFilter.test(target)) {
      return;
    }
    match(source, target);
  }

  /**
   * Matching mode: checks the segment start-&gt;target against all waypoints and,
   * on a better match, updates the corresponding {@link MatchedWaypoint}.
   * Segments that are part of an island are ignored.
   * <p>
   * Check mode: only checks whether the segment lies within the radius of at
   * least one waypoint.
   *
   * @param start  start node of the segment
   * @param target target node of the segment
   * @return the distance in meter between start and target, negative if the segment
   * matched at least one waypoint
   */
  public double match(GraphNode start, GraphNode target) {
    if (islandNodes != null && !islandNodes.isEmpty()
      && islandNodes.contains(start.getIdFromPos())
      && islandNodes.contains(target.getIdFromPos())) {
      return 0.;
    }

    int lon1 = start.iLon;
    int lat1 = start.iLat;
    int lon2 = target.iLon;
    int lat2 = target.iLat;

    double[] lonlat2m = CheapRuler.getLonLatToMeterScales((lat1 + lat2) >> 1);
    double dlon2m = lonlat2m[0];
    double dlat2m = lonlat2m[1];

    double dx = (lon2 - lon1) * dlon2m;
    double dy = (lat2 - lat1) * dlat2m;
    double d = Math.sqrt(dy * dy + dx * dx);

    if (d == 0.) {
      return 0.;
    }
    boolean matched = false;
    for (int i = 0; i < waypoints.size(); i++) {
      MatchedWaypoint mwp = waypoints.get(i);
      GraphNode wp = mwp.waypoint;
      double x1 = (lon1 - wp.iLon) * dlon2m;
      double y1 = (lat1 - wp.iLat) * dlat2m;
      double x2 = (lon2 - wp.iLon) * dlon2m;
      double y2 = (lat2 - wp.iLat) * dlat2m;
      double r12 = x1 * x1 + y1 * y1;
      double r22 = x2 * x2 + y2 * y2;
      double radius = Math.abs(r12 < r22 ? y1 * dx - x1 * dy : y2 * dx - x2 * dy) / d;

      if (radius <= mwp.radius) {
        double s1 = x1 * dx + y1 * dy;
        double s2 = x2 * dx + y2 * dy;

        if (s1 < 0.) {
          s1 = -s1;
          s2 = -s2;
        }
        if (s2 > 0.) {
          radius = Math.sqrt(s1 < s2 ? r12 : r22);
          if (radius > mwp.radius)
            continue;
        }
        matched = true;
        if (!update) {
          break;
        }
        // new match for that waypoint
        mwp.radius = radius; // shortest distance to way
        mwp.node1 = new GraphNode( start.getIdFromPos() );
        mwp.node2 = new GraphNode( target.getIdFromPos() );

        // calculate crosspoint
        if (s2 < 0.) {
          double wayfraction = -s2 / (d * d);
          double xm = x2 - wayfraction * dx;
          double ym = y2 - wayfraction * dy;
          mwp.crossPoint = new GraphNode((int) (xm / dlon2m + wp.iLon), (int) (ym / dlat2m + wp.iLat));
        } else if (s1 > s2) {
          mwp.crossPoint = new GraphNode(lon2, lat2);
        } else {
          mwp.crossPoint = new GraphNode(lon1, lat1);
        }
      }
    }
    return matched ? -d : d;
  }
}
