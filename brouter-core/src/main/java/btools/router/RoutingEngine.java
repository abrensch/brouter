package btools.router;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import btools.mapaccess.MatchedWaypoint;
import btools.mapaccess.GraphProvider;
import btools.mapaccess.GraphNode;
import btools.mapaccess.GraphNodeNamed;

public class RoutingEngine {

  protected List<GraphNodeNamed> waypoints;
  protected List<MatchedWaypoint> matchedWaypoints;

  private static final int MAXNODES_ISLAND_CHECK = 500;
  private static final int MAX_ISLAND_RETRIES = 5;

  protected RoutingContext routingContext;

  public double airDistanceCostFactor;

  private OsmTrack guideTrack;

  private long maxRunningTime;

  public OsmTrack doRun(File segmentDir, File profileDir,
                    List<GraphNodeNamed> waypoints, RoutingContext rc, long maxRunningTime) {
    this.waypoints = waypoints;
    this.routingContext = rc;
    if (waypoints.size() < 2) {
      throw new IllegalArgumentException("we need two lat/lon points at least!");
    }
    try {
      ProfileCache.parseProfile(profileDir, rc);
    } catch (Throwable t) {
      throw convertException( t );
    }
    try (GraphProvider graphProvider = new GraphProvider(segmentDir, "gd5", routingContext.expCtxWay::validate)) {
      this.maxRunningTime = maxRunningTime;
      int nsections = waypoints.size() - 1;
      OsmTrack[] refTracks = new OsmTrack[nsections]; // used ways for alternatives
      OsmTrack[] lastTracks = new OsmTrack[nsections];
      ArrayList<String> messageList = new ArrayList<>();
      int alternativeIdx = routingContext.alternativeIdx;;
      if ( alternativeIdx < 0 || alternativeIdx > 3) {
        throw new IllegalArgumentException( "alternativeIdx out of range: " + alternativeIdx );
      }
      for (int i = 0; ; i++) {
        OsmTrack track = findTrack(graphProvider, refTracks, lastTracks);
        track.message = "track-length = " + track.distance + " filtered ascend = " + track.ascend
          + " plain-ascend = " + track.plainAscend + " cost=" + track.cost;
        if (track.energy != 0) {
          track.message += " energy=" + Formatter.getFormattedEnergy(track.energy) + " time=" + Formatter.getFormattedTime2(track.getTotalSeconds());
        }
        track.name = "brouter" + "_" + i;

        messageList.add(track.message);
        track.messageList = messageList;
        if (i == alternativeIdx) {
          return track;
        }
      }
    } catch (Throwable t) {
      throw convertException( t );
    } finally {
      ProfileCache.releaseProfile(routingContext);
    }
  }

  private RuntimeException convertException( Throwable t ) {
    if ( t instanceof RuntimeException re && re.getMessage() != null ) {
      return re;
    }
    return new RuntimeException(t.toString(),t);
  }

  // fills NoData elevations: start with the first real one, then carry the last real one to the right
  private void postElevationCheck(OsmTrack track) {
    short last = GraphNode.NO_ELEV;
    for (OsmPathElement n : track.nodes) {
      if (n.getSElev() != GraphNode.NO_ELEV) {
        last = n.getSElev();
        break;
      }
    }
    last = last == GraphNode.NO_ELEV ? 0 : last;
    for (OsmPathElement n : track.nodes) {
      if (n.getSElev() == GraphNode.NO_ELEV) {
        n.setSElev(last);
        if (n.message != null) {
          n.message.ele = last;
        }
      } else {
        last = n.getSElev();
      }
    }
  }

  /**
   * Matches the waypoints to the routing graph. Includes the island check:
   * every waypoint must be able to leave and to be reached (restricted search
   * in both directions). If a waypoint was matched into a routing island,
   * the island nodes are blacklisted and the matching is repeated.
   */
  private void matchWaypoints(GraphProvider graphProvider) {

    Set<Long> islandNodes = null; // blacklist for waypoint matching

    for (int retries = 0; ; retries++) {
      matchedWaypoints = new ArrayList<>();
      for (GraphNodeNamed wp : waypoints) {
        MatchedWaypoint mwp = new MatchedWaypoint();
        mwp.waypoint = wp;
        mwp.name = wp.name;
        matchedWaypoints.add(mwp);
      }
      resetCache(graphProvider, false);
      graphProvider.matchWaypointsToNodes(matchedWaypoints, routingContext.waypointCatchingRange, 1, islandNodes);

      try {
        checkIslands(graphProvider);
        return;
      } catch (RoutingIslandException rie) {
        if (retries >= MAX_ISLAND_RETRIES) {
          throw new IllegalArgumentException("routing island detected, retry limit reached");
        }
        if (islandNodes == null) {
          islandNodes = new HashSet<>(); // blacklist for waypoint matching
        }
        islandNodes.addAll(rie.getIslandNodes());
      }
    }
  }

  private void checkIslands(GraphProvider graphProvider) {
    airDistanceCostFactor = 0.;
    try {
      for (int i = 0; i < matchedWaypoints.size() - 1; i++) {
        MatchedWaypoint from = matchedWaypoints.get(i);
        MatchedWaypoint to = matchedWaypoints.get(i + 1);

        // an island is reported by a RoutingIslandException, a result
        // (track or null for the node limit) means there is none
        routingContext.inverseDirection = false;
        findTrack(graphProvider, "start-island-check", from, to, null, null, MAXNODES_ISLAND_CHECK);
        routingContext.inverseDirection = true;
        findTrack(graphProvider, "target-island-check", to, from, null, null, MAXNODES_ISLAND_CHECK);
      }
    } finally {
      routingContext.inverseDirection = false;
    }
  }

  private OsmTrack findTrack(GraphProvider graphProvider, OsmTrack[] refTracks, OsmTrack[] lastTracks) {
    OsmTrack totaltrack = new OsmTrack();

    if (matchedWaypoints == null) { // could exist from the previous alternative level
      matchWaypoints(graphProvider);
    }

    for (int i = 0; i < matchedWaypoints.size() - 1; i++) {
      if (lastTracks[i] != null) {
        if (refTracks[i] == null) refTracks[i] = new OsmTrack();
        refTracks[i].addNodes(lastTracks[i]);
      }

      OsmTrack seg;
      if (routingContext.inverseRouting) {
        routingContext.inverseDirection = true;
        seg = searchTrack(graphProvider, matchedWaypoints.get(i + 1), matchedWaypoints.get(i), refTracks[i]);
        routingContext.inverseDirection = false;
      } else {
        seg = searchTrack(graphProvider, matchedWaypoints.get(i), matchedWaypoints.get(i + 1), refTracks[i]);
      }

      totaltrack.appendTrack(seg);
      lastTracks[i] = seg;
    }

    postElevationCheck(totaltrack);

    recalcTrack(totaltrack);

    totaltrack.processVoiceHints(routingContext);


    return totaltrack;
  }

  // elevation statistics (filtered and plain ascend)
  private void recalcTrack(OsmTrack t) {
    double eleFactor = routingContext.inverseRouting ? 0.25 : -0.25;
    double ascend = 0;
    double ehb = 0.;
    OsmPathElement first = null;
    OsmPathElement last = null;
    for (OsmPathElement n : t.nodes) {
      if (last == null) {
        first = n;
      } else {
        ehb += (last.getSElev() - n.getSElev()) * eleFactor;
        if (ehb > 0) {
          ascend += ehb;
          ehb = 0;
        } else if (ehb < -10) {
          ehb = -10;
        }
      }
      last = n;
    }
    t.ascend = (int) ascend;
    if (first != null) {
      t.plainAscend = (int) ((first.getSElev() - last.getSElev()) * eleFactor + 0.5);
    }
  }

  private OsmTrack searchTrack(GraphProvider graphProvider, MatchedWaypoint startWp, MatchedWaypoint endWp, OsmTrack refTrack) {
    OsmTrack track = null;
    double[] airDistanceCostFactors = new double[]{
      routingContext.pass1coefficient,
      routingContext.pass2coefficient
    };

    for (int cfi = 0; cfi < airDistanceCostFactors.length; cfi++) {
      airDistanceCostFactor = airDistanceCostFactors[cfi];

      if (airDistanceCostFactor < 0.) {
        continue;
      }

      OsmTrack t = findTrack(graphProvider, cfi == 0 ? "pass0" : "pass1", startWp, endWp, track, refTrack);

      if (t != null) {
        track = t;
      } else {
        throw new IllegalArgumentException("no track found at pass=" + cfi);
      }
    }
    if (track == null) throw new IllegalArgumentException("no track found");

    // final run for verbose log info and detail nodes
    airDistanceCostFactor = 0.;
    guideTrack = track;
    try {
      OsmTrack tt = findTrack(graphProvider, "re-tracking", startWp, endWp, null, refTrack);
      if (tt == null) throw new IllegalArgumentException("error re-tracking track");
      return tt;
    } finally {
      guideTrack = null;
    }
  }


  private void resetCache(GraphProvider graphProvider, boolean detailed) {
    routingContext.expCtxWay.setDecodeForbidden(detailed);
    graphProvider.clean();
  }

  private OsmTrack findTrack(GraphProvider graphProvider, String operationName, MatchedWaypoint startWp, MatchedWaypoint endWp, OsmTrack costCuttingTrack, OsmTrack refTrack) {
    return findTrack(graphProvider, operationName, startWp, endWp, costCuttingTrack, refTrack, 0);
  }

  private OsmTrack findTrack(GraphProvider graphProvider, String operationName, MatchedWaypoint startWp, MatchedWaypoint endWp, OsmTrack costCuttingTrack, OsmTrack refTrack, int nodeLimit) {
    try {
      List<GraphNode> wpts2 = new ArrayList<>();
      wpts2.add(startWp.waypoint);
      wpts2.add(endWp.waypoint);
      routingContext.createNogoMatcher(wpts2 );

      boolean detailed = guideTrack != null;
      resetCache(graphProvider, detailed);

      return PathFinder.findTrack(graphProvider, routingContext, guideTrack, operationName, startWp, endWp,
        costCuttingTrack, refTrack, nodeLimit, airDistanceCostFactor, maxRunningTime);
    } finally {
      graphProvider.clean();
    }
  }


}
