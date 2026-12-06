package btools.router;

import java.util.HashSet;
import java.util.Set;

import btools.mapaccess.GraphLink;
import btools.mapaccess.GraphNode;
import btools.mapaccess.GraphNodeNamed;
import btools.mapaccess.MatchedWaypoint;
import btools.mapaccess.NodesCache;
import btools.mapaccess.WaypointInserter;
import btools.util.SortedHeap;

/**
 * A single path search (Dijkstra/A*) between two matched waypoints.
 */
final class PathFinder {

  /**
   * Searches the cheapest path (A*) between two matched waypoints.
   * <p>
   * With {@code nodeLimit > 0} the search is an island check: it returns {@code null}
   * when that many nodes were processed (no island). If the open set is exhausted
   * before reaching the limit, a {@link RoutingIslandException} with the visited nodes is thrown.
   *
   * @param nodesCache            the nodes cache used to load and expand nodes
   * @param routingContext        the routing context (profile, monitor, path factory)
   * @param guideTrack            optional track to follow strictly (detailed re-routing), or {@code null}
   * @param operationName         name of the operation, used in timeout messages
   * @param startWp               the matched start waypoint
   * @param endWp                 the matched end waypoint
   * @param costCuttingTrack      optional track used to cut down the maximum total cost
   * @param refTrack              optional reference track used to favor an alternative
   * @param nodeLimit             if {@code > 0}, the node limit for the island check; 0 for a normal search
   * @param airDistanceCostFactor weight of the air distance to the end point in the heap key
   *                              (0 = Dijkstra, 1 = A-Star, {@code > 1} = inexact pre-search
   * @param maxRunningTime        maximum running time in milliseconds, or {@code <= 0} for no limit
   * @return the found track, or {@code null} if no track was found or the node limit was reached
   * @throws IllegalArgumentException if the operation timed out or was terminated by the watchdog
   * @throws RoutingIslandException   if the search was exhausted during an island check
   */
  static OsmTrack findTrack(NodesCache nodesCache, RoutingContext routingContext, OsmTrack guideTrack,
                            String operationName, MatchedWaypoint startWp, MatchedWaypoint endWp,
                            OsmTrack costCuttingTrack, OsmTrack refTrack, int nodeLimit,
                            double airDistanceCostFactor, long maxRunningTime) {

    final long startTime = System.currentTimeMillis();

    // visitedNodes are collected during island check only
    Set<Long> visitedNodes = nodeLimit == 0 ? null : new HashSet<>();

    int maxTotalCost = guideTrack != null ? guideTrack.cost + 5000 : 1000000000;

    GraphNodeNamed endPos = new GraphNodeNamed(endWp.crossPoint);

    // insert the start- and end-crosspoints into the graph
    WaypointInserter inserter = new WaypointInserter(nodesCache, startWp, endWp);

    SortedHeap<OsmPath> openSet = new SortedHeap<>();
    for (GraphNode n : inserter.getInsertedNodes()) {
      if (n.hasBits(GraphNode.STARTNODE_BIT)) {
        OsmPath startPath = routingContext.createPath(new GraphLink(null, n));
        openSet.add(0, startPath);
      }
    }

    for (; ; ) {
      if (routingContext.monitor.isTerminated()) {
        throw new IllegalArgumentException("operation killed by thread-priority-watchdog after " + (System.currentTimeMillis() - startTime) / 1000 + " seconds");
      }

      if (maxRunningTime > 0 && System.currentTimeMillis() - startTime > maxRunningTime) {
        throw new IllegalArgumentException(operationName + " timeout after " + (maxRunningTime / 1000) + " seconds");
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

      if (sourceNode != null) {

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
      nodesCache.expandNode(currentNode);

      if (visitedNodes != null && !path.didEnterDestinationArea()) {
        visitedNodes.add(currentNode.getIdFromPos());
      }

      if (currentNode.hasBits(GraphNode.ENDNODE_BIT)) {
        // track found, compile
        return compileTrack(path, routingContext, guideTrack);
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
          if (nextId != guideNode.getIdFromPos()) {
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
            openSet.add(testPath.cost + (int) (testPath.airDistance * airDistanceCostFactor), testPath);
          }
        }
      }
    }

    if (visitedNodes != null) { // island check exhausted below the node limit
      throw new RoutingIslandException(visitedNodes);
    }

    return null;
  }


  /**
   * Compiles the final track by walking the path chain back from the end node.
   *
   * @param path           the path that reached the end node
   * @param routingContext the routing context (determines inverse routing)
   * @param guideTrack     the guide track, or {@code null}; if set, missing messages are
   *                       created and detours are copied to the result
   * @return the compiled track
   */
  private static OsmTrack compileTrack(OsmPath path, RoutingContext routingContext, OsmTrack guideTrack) {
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
}
