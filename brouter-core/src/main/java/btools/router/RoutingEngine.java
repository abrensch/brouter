package btools.router;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import btools.mapaccess.MatchedWaypoint;
import btools.mapaccess.NodesCache;
import btools.mapaccess.GraphLink;
import btools.mapaccess.GraphNode;
import btools.mapaccess.GraphNodeNamed;
import btools.mapaccess.WaypointInserter;
import btools.util.SortedHeap;

public class RoutingEngine {

  protected List<GraphNodeNamed> waypoints;
  protected List<MatchedWaypoint> matchedWaypoints;

  private static final int MAXNODES_ISLAND_CHECK = 500;
  private static final int MAX_ISLAND_RETRIES = 5;
  private Set<Long> islandNodes = null; // blacklist for waypoint matching


  protected OsmTrack foundTrack = new OsmTrack();

  protected String errorMessage = null;

  private volatile boolean terminated;

  protected File segmentDir;
  protected RoutingContext routingContext;

  public double airDistanceCostFactor;

  private OsmTrack guideTrack;

  private long startTime;
  private long maxRunningTime;

  public RoutingEngine(File segmentDir, File profileDir,
                       List<GraphNodeNamed> waypoints, RoutingContext rc) {
    this.segmentDir = segmentDir;
    this.waypoints = waypoints;
    this.routingContext = rc;

    ProfileCache.parseProfile(profileDir, rc);
  }

  public void doRun(long maxRunningTime) {
    if (waypoints.size() < 2) {
      throw new IllegalArgumentException("we need two lat/lon points at least!");
    }
    try (NodesCache nodesCache = new NodesCache(segmentDir, "gd5", routingContext.expCtxWay)) {
      startTime = System.currentTimeMillis();
      this.maxRunningTime = maxRunningTime;
      int nsections = waypoints.size() - 1;
      OsmTrack[] refTracks = new OsmTrack[nsections]; // used ways for alternatives
      OsmTrack[] lastTracks = new OsmTrack[nsections];
      OsmTrack track = null;
      ArrayList<String> messageList = new ArrayList<>();
      for (int i = 0; ; i++) {
        track = findTrack(nodesCache, refTracks, lastTracks);
        track.message = "track-length = " + track.distance + " filtered ascend = " + track.ascend
          + " plain-ascend = " + track.plainAscend + " cost=" + track.cost;
        if (track.energy != 0) {
          track.message += " energy=" + Formatter.getFormattedEnergy(track.energy) + " time=" + Formatter.getFormattedTime2(track.getTotalSeconds());
        }
        track.name = "brouter" + "_" + i;

        messageList.add(track.message);
        track.messageList = messageList;
        if (i == routingContext.getAlternativeIdx(0, 3)) {
          foundTrack = track;
        } else {
          continue;
        }
        break;
      }
    } catch (IllegalArgumentException e) {
      setError(e);
    } catch (Exception e) {
      setError(e);
    } catch (Error e) {
      cleanOnOOM();
      setError(e);
    } finally {
      ProfileCache.releaseProfile(routingContext);
    }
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

  private void setError(Throwable t) {
    errorMessage = t instanceof RuntimeException ? t.getMessage() : t.toString();
  }

  public void cleanOnOOM() {
    terminate();
  }

  /**
   * Matches the waypoints to the routing graph. Includes the island check:
   * every waypoint must be able to leave and to be reached (restricted search
   * in both directions). If a waypoint was matched into a routing island,
   * the island nodes are blacklisted and the matching is repeated.
   */
  private void matchWaypoints(NodesCache nodesCache) {
    for (int retries = 0; ; retries++) {
      matchedWaypoints = new ArrayList<>();
      for (GraphNodeNamed wp : waypoints) {
        MatchedWaypoint mwp = new MatchedWaypoint();
        mwp.waypoint = wp;
        mwp.name = wp.name;
        matchedWaypoints.add(mwp);
      }
      matchWaypointsToNodes(nodesCache, matchedWaypoints);

      try {
        checkIslands(nodesCache);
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

  private void checkIslands(NodesCache nodesCache) {
    airDistanceCostFactor = 0.;
    try {
      for (int i = 0; i < matchedWaypoints.size() - 1; i++) {
        MatchedWaypoint from = matchedWaypoints.get(i);
        MatchedWaypoint to = matchedWaypoints.get(i + 1);

        // an island is reported by a RoutingIslandException, a result
        // (track or null for the node limit) means there is none
        routingContext.inverseDirection = false;
        findTrack(nodesCache, "start-island-check", from, to, null, null, MAXNODES_ISLAND_CHECK);
        routingContext.inverseDirection = true;
        findTrack(nodesCache, "target-island-check", to, from, null, null, MAXNODES_ISLAND_CHECK);
      }
    } finally {
      routingContext.inverseDirection = false;
    }
  }

  private OsmTrack findTrack(NodesCache nodesCache, OsmTrack[] refTracks, OsmTrack[] lastTracks) {
    OsmTrack totaltrack = new OsmTrack();

    if (matchedWaypoints == null) { // could exist from the previous alternative level
      matchWaypoints(nodesCache);
    }

    OsmPath.seg = 1; // set segment counter
    for (int i = 0; i < matchedWaypoints.size() - 1; i++) {
      if (lastTracks[i] != null) {
        if (refTracks[i] == null) refTracks[i] = new OsmTrack();
        refTracks[i].addNodes(lastTracks[i]);
      }

      OsmTrack seg;
      if (routingContext.inverseRouting) {
        routingContext.inverseDirection = true;
        seg = searchTrack(nodesCache, matchedWaypoints.get(i + 1), matchedWaypoints.get(i), refTracks[i]);
        routingContext.inverseDirection = false;
      } else {
        seg = searchTrack(nodesCache, matchedWaypoints.get(i), matchedWaypoints.get(i + 1), refTracks[i]);
      }
      if (seg == null)
        return null;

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

  // geometric position matching finding the nearest routable way-section
  private void matchWaypointsToNodes(NodesCache nodesCache, List<MatchedWaypoint> unmatchedWaypoints) {
    resetCache(nodesCache, false);
    nodesCache.matchWaypointsToNodes(unmatchedWaypoints, routingContext.waypointCatchingRange, islandNodes);
  }

  private OsmTrack searchTrack(NodesCache nodesCache, MatchedWaypoint startWp, MatchedWaypoint endWp, OsmTrack refTrack) {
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

      OsmTrack t = findTrack(nodesCache, cfi == 0 ? "pass0" : "pass1", startWp, endWp, track, refTrack);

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
    startTime = System.currentTimeMillis(); // reset timeout...
    try {
      OsmTrack tt = findTrack(nodesCache, "re-tracking", startWp, endWp, null, refTrack);
      if (tt == null) throw new IllegalArgumentException("error re-tracking track");
      return tt;
    } finally {
      guideTrack = null;
    }
  }


  private void resetCache(NodesCache nodesCache, boolean detailed) {
    routingContext.expCtxWay.setDecodeForbidden(detailed);
    nodesCache.clean();
  }

  private OsmTrack findTrack(NodesCache nodesCache, String operationName, MatchedWaypoint startWp, MatchedWaypoint endWp, OsmTrack costCuttingTrack, OsmTrack refTrack) {
    return findTrack(nodesCache, operationName, startWp, endWp, costCuttingTrack, refTrack, 0);
  }

  private OsmTrack findTrack(NodesCache nodesCache, String operationName, MatchedWaypoint startWp, MatchedWaypoint endWp, OsmTrack costCuttingTrack, OsmTrack refTrack, int nodeLimit) {
    try {
      List<GraphNode> wpts2 = new ArrayList<>();
      wpts2.add(startWp.waypoint);
      wpts2.add(endWp.waypoint);
      routingContext.createNogoMatcher(wpts2 );

      boolean detailed = guideTrack != null;
      resetCache(nodesCache, detailed);

      return _findTrack(nodesCache, operationName, startWp, endWp, costCuttingTrack, refTrack, nodeLimit);
    } finally {
      nodesCache.clean();
    }
  }


  /**
   * @param nodeLimit if &gt; 0, the search is an island check: it returns null when
   *                  that many nodes were processed (no island)
   */
  private OsmTrack _findTrack(NodesCache nodesCache, String operationName, MatchedWaypoint startWp, MatchedWaypoint endWp, OsmTrack costCuttingTrack, OsmTrack refTrack, int nodeLimit) {
    // only collected while below the island-size threshold, as they are
    // only used if the search is exhausted below that threshold
    Set<Long> visitedNodes = nodeLimit == 0 ? null : new HashSet<>();

    int maxTotalCost = guideTrack != null ? guideTrack.cost + 5000 : 1000000000;



    GraphNodeNamed endPos = new GraphNodeNamed(endWp.crossPoint);

    // insert the start- and end-crosspoints into the graph
    WaypointInserter inserter = new WaypointInserter(nodesCache, startWp, endWp);

    SortedHeap<OsmPath> openSet = new SortedHeap<>();
    for (GraphNode n : inserter.getInsertedNodes()) {
      if (n.hasBits(GraphNode.STARTNODE_BIT)) {
        addToOpenset(openSet, routingContext.createPath(new GraphLink(null, n)));
      }
    }

    for (; ; ) {
      if (terminated) {
        throw new IllegalArgumentException("operation killed by thread-priority-watchdog after " + (System.currentTimeMillis() - startTime) / 1000 + " seconds");
      }

      if (maxRunningTime > 0) {
        long timeout = maxRunningTime;
        if (System.currentTimeMillis() - startTime > timeout) {
          throw new IllegalArgumentException(operationName + " timeout after " + (timeout / 1000) + " seconds");
        }
      }

      OsmPath path = openSet.popLowestKeyValue();
      if (path == null) {
        break;
      }

      if (nodeLimit > 0 && --nodeLimit == 0) { // node-limit for island search
        return null;
      }


      GraphLink currentLink = path.getLink();
      GraphNode sourceNode = path.getSourceNode();
      GraphNode currentNode = path.getTargetNode();

      if (sourceNode != null ) {

        if (!sourceNode.unlinkLink(currentLink)) {
          continue; // probably processed by another path
        }
        // if the counterlink is alive, remove it
        // (a no-op if it is not in the current node's chain)
        if (!routingContext.considerTurnRestrictions) {
          currentNode.unlinkLink(currentLink);
        }
      }

      // make currentNode and all its link targets non-hollow (unloadable targets get unlinked)
      nodesCache.expandNode( currentNode );

      if ( visitedNodes != null && !path.didEnterDestinationArea()) {
        visitedNodes.add(currentNode.getIdFromPos());
      }

      if (currentNode.hasBits(GraphNode.ENDNODE_BIT)) {
        // track found, compile
        return compileTrack(path);
      }

      // check for a match with the cost-cutting-track (only for network nodes to save cpu time)
      if (costCuttingTrack != null && sourceNode != null && !sourceNode.hasBits(GraphNode.TRANSFERNODE_BIT)) {
        OsmPathElement pe = costCuttingTrack.getLink(sourceNode.getIdFromPos(), currentNode.getIdFromPos());
        if (pe != null) {
          int costEstimate = path.cost
            + path.elevationCorrection()
            + (costCuttingTrack.cost - pe.cost);
          if (costEstimate < maxTotalCost) {
            maxTotalCost = costEstimate;
          }
        }
      }


      // recheck cutoff before doing expensive stuff
      int addDiff = 100;
      if (path.cost + path.airDistance > maxTotalCost + addDiff) {
        continue;
      }


      routingContext.firstPrePath = null;

      for (GraphLink link = currentNode.firstLink; link != null; link = link.getNext(currentNode)) {

        if (link == currentLink) {
          continue; // no u-turn on the same link (2-node-loops via another link are allowed)
        }

        OsmPrePath prePath = routingContext.createPrePath(path, link);
        if (prePath != null) {
          prePath.next = routingContext.firstPrePath;
          routingContext.firstPrePath = prePath;
        }
      }

      for (GraphLink link = currentNode.firstLink; link != null; link = link.getNext(currentNode)) {
        GraphNode nextNode = link.getTarget(currentNode);

        if (link == currentLink) {
          continue; // no u-turn on the same link (2-node-loops via another link are allowed)
        }

        if (guideTrack != null) {
          int gidx = path.treeDepth + 1;
          if (gidx >= guideTrack.nodes.size()) {
            continue;
          }
          OsmPathElement guideNode = guideTrack.nodes.get(routingContext.inverseRouting ? guideTrack.nodes.size() - 1 - gidx : gidx);
          long nextId = nextNode.getIdFromPos();
          if (nextId != guideNode.getIdFromPos() ) {
            // not along the guide-track, discard, but register for voice-hint processing
            if (routingContext.turnInstructionMode > 0) {
              OsmPath detour = routingContext.createPath(path, link, refTrack, true);
              if (detour.cost >= 0. && !nextNode.hasBits(GraphNode.STARTNODE_BIT)) {
                guideTrack.registerDetourForId(currentNode.getIdFromPos(), OsmPathElement.create(detour));
              }
            }
            continue;
          }
        }

        OsmPath testPath = routingContext.createPath(path, link, refTrack, guideTrack != null);
        if (testPath.cost >= 0 &&
          (testPath.sourceNode.getIdFromPos() != testPath.targetNode.getIdFromPos())) {
          testPath.airDistance = nextNode.calcDistance(endPos);

          if (nextNode.hasBits(GraphNode.ENDNODE_BIT) || testPath.cost + testPath.airDistance <= maxTotalCost + addDiff) {
            testPath.treeDepth = path.treeDepth + 1;
            addToOpenset(openSet, testPath);
          }
        }
      }
    }

    if (visitedNodes != null) { // island check exhausted below the node limit
      throw new RoutingIslandException(visitedNodes);
    }

    return null;
  }


  private void addToOpenset(SortedHeap<OsmPath> openSet, OsmPath path) {
    if (path.cost >= 0) {
      openSet.add(path.cost + (int) (path.airDistance * airDistanceCostFactor), path);
    }
  }

  private OsmTrack compileTrack(OsmPath path) {
    OsmPathElement element = OsmPathElement.create(path);


    float totalTime = element.getTime();
    float totalEnergy = element.getEnergy();

    OsmTrack track = new OsmTrack();
    track.cost = path.cost;
    track.energy = (int) path.getTotalEnergy();

    int distance = 0;

    while (element != null) {
      if (guideTrack != null && element.message == null) {
        element.message = new MessageData();
      }
      OsmPathElement nextElement = element.origin;
      // ignore double element
      if (nextElement != null && nextElement.positionEquals(element)) {
        element = nextElement;
        continue;
      }
      if (routingContext.inverseRouting) {
        element.setTime(totalTime - element.getTime());
        element.setEnergy(totalEnergy - element.getEnergy());
        track.appendNode(element);
      } else {
        track.addNode(element);
      }

      if (nextElement != null) {
        distance += element.calcDistance(nextElement);
      }
      element = nextElement;
    }
    track.distance = distance;

    // for final track..
    if (guideTrack != null) {
      track.copyDetours(guideTrack);
    }
    return track;
  }

  public OsmTrack getFoundTrack() {
    return foundTrack;
  }

  public String getErrorMessage() {
    return errorMessage;
  }

  public void terminate() {
    terminated = true;
  }
}
