/**
 * Container for a track
 *
 * @author ab
 */
package btools.router;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import btools.mapaccess.GraphNode;

public final class OsmTrack {
  final public static String version = "1.7.3";
  final public static String versionDate = "19082023";

  private final List<OsmPathElement> mutableNodes = new ArrayList<>();

  /**
   * Read-only view of the track nodes. Modify only via addNode/appendNode,
   * so that nodes and nodesMap stay in sync.
   */
  public final List<OsmPathElement> nodes = Collections.unmodifiableList(mutableNodes);

  public int distance;
  public int ascend;
  public int plainAscend;
  public int cost;
  public int energy;

  public VoiceHintList voiceHints;

  public String message = null;
  public List<String> messageList = null;

  public String name = "unset";


  private final Map<Long, List<OsmPathElement>> nodesMap = new HashMap<>();

  private final Map<Long, List<OsmPathElement>> detourMap = new HashMap<>();


  public void addNode(OsmPathElement node) {
    mutableNodes.add(0, node);
    nodesMap.computeIfAbsent(node.getIdFromPos(), k -> new ArrayList<>(1)).add(0, node);
  }

  public void appendNode(OsmPathElement node) {
    mutableNodes.add(node);
    nodesMap.computeIfAbsent(node.getIdFromPos(), k -> new ArrayList<>(1)).add(node);
  }

  public void registerDetourForId(long id, OsmPathElement detour) {
    detourMap.computeIfAbsent(id, k -> new ArrayList<>(1)).add(detour);
  }

  public void copyDetours(OsmTrack source) {
    detourMap.clear();
    detourMap.putAll(source.detourMap);
  }

  public void addDetours(OsmTrack source) {
    for (Map.Entry<Long, List<OsmPathElement>> entry : source.detourMap.entrySet()) {
      long id = entry.getKey();
      if (!detourMap.containsKey(id) && source.nodesMap.containsKey(id)) {
        detourMap.put(id, entry.getValue());
      }
    }
  }

  public List<String> aggregateMessages() {
    ArrayList<String> res = new ArrayList<>();
    MessageData current = null;
    for (OsmPathElement n : nodes) {
      if (n.message != null && n.message.wayKeyValues != null) {
        MessageData md = n.message.copy();
        if (current != null) {
          if (current.nodeKeyValues != null || !current.wayKeyValues.equals(md.wayKeyValues)) {
            res.add(current.toMessage());
          } else {
            md.add(current);
          }
        }
        current = md;
      }
    }
    if (current != null) {
      res.add(current.toMessage());
    }
    return res;
  }

  public void addNodes(OsmTrack t) {
    for (OsmPathElement n : t.nodes)
      addNode(n);
  }

  public boolean containsNode(GraphNode node) {
    return nodesMap.containsKey(node.getIdFromPos());
  }

  public OsmPathElement getLink(long n1, long n2) {
    List<OsmPathElement> list = nodesMap.get(n2);
    if (list != null) {
      for (int i = 0; i < list.size(); i++) {
        OsmPathElement node = list.get(i);
        OsmPathElement e1 = node.origin;
        if (e1 != null && e1.getIdFromPos() == n1) {
          return node;
        }
      }
    }
    return null;
  }

  public void appendTrack(OsmTrack t) {
    int ourSize = nodes.size();
    if (ourSize > 0 && t.nodes.size() > 1) {
      OsmPathElement olde = nodes.get(ourSize - 1);
      t.nodes.get(1).origin = olde;
    }
    float t0 = ourSize > 0 ? nodes.get(ourSize - 1).getTime() : 0;
    float e0 = ourSize > 0 ? nodes.get(ourSize - 1).getEnergy() : 0;
    for (int i = 0; i < t.nodes.size(); i++) {
      OsmPathElement e = t.nodes.get(i);
      if (i == 0 && ourSize > 0 && nodes.get(ourSize - 1).getSElev() == Short.MIN_VALUE)
        nodes.get(ourSize - 1).setSElev(e.getSElev());
      if (i > 0 || ourSize == 0) {
        e.setTime(e.getTime() + t0);
        e.setEnergy(e.getEnergy() + e0);
        appendNode(e);
      }
    }

    if (t.voiceHints != null) {
      if (ourSize > 0) {
        for (VoiceHint hint : t.voiceHints.list) {
          hint.indexInTrack = hint.indexInTrack + ourSize - 1;
        }
      }
      if (voiceHints == null) {
        voiceHints = t.voiceHints;
      } else {
        voiceHints.list.addAll(t.voiceHints.list);
      }
    } else {
      addDetours(t);
    }

    distance += t.distance;
    ascend += t.ascend;
    plainAscend += t.plainAscend;
    cost += t.cost;
    energy = (int) nodes.get(nodes.size() - 1).getEnergy();
  }

  public VoiceHint getVoiceHint(int i) {
    if (voiceHints == null) return null;
    for (VoiceHint hint : voiceHints.list) {
      if (hint.indexInTrack == i) {
        return hint;
      }
    }
    return null;
  }



  public int getTotalSeconds() {
    float s = nodes.size() < 2 ? 0 : nodes.get(nodes.size() - 1).getTime() - nodes.get(0).getTime();
    return (int) (s + 0.5);
  }

  public void processVoiceHints(RoutingContext rc) {
    voiceHints = new VoiceHintList();
    voiceHints.setTransportMode(rc.carMode, rc.bikeMode);
    voiceHints.turnInstructionMode = rc.turnInstructionMode;

    if (detourMap.isEmpty()) {
      return;
    }
    int nodeNr = nodes.size() - 1;
    OsmPathElement node = nodes.get(nodeNr);
    List<VoiceHint> inputs = new ArrayList<>();
    while (node != null) {
      if (node.origin != null) {
        VoiceHint input = new VoiceHint();
        inputs.add(input);
        input.ilat = node.origin.getILat();
        input.ilon = node.origin.getILon();
        input.selev = node.origin.getSElev();
        input.indexInTrack = --nodeNr;
        input.goodWay = node.message;
        input.oldWay = node.origin.message == null ? node.message : node.origin.message;
        List<OsmPathElement> detours = detourMap.get(node.origin.getIdFromPos());
        if (nodeNr >= 0 && detours != null) {
          for (OsmPathElement e : detours) {
            input.addBadWay(startSection(e, node.origin));
          }
        }
      }
      node = node.origin;
    }

    VoiceHintProcessor vproc = new VoiceHintProcessor(rc.turnInstructionCatchingRange, rc.turnInstructionRoundabouts);
    List<VoiceHint> results = vproc.process(inputs);

    double minDistance = getMinDistance();
    List<VoiceHint> resultsLast = vproc.postProcess(results, rc.turnInstructionCatchingRange, minDistance);
    for (VoiceHint hint : resultsLast) {
      voiceHints.list.add(hint);
    }

  }

  int getMinDistance() {
    if (voiceHints != null) {
      switch (voiceHints.getTransportMode()) {
        case "car":
          return 20;
        case "bike":
          return 5;
        case "foot":
          return 3;
        default:
          return 5;
      }
    }
    return 2;
  }

  public float getVoiceHintTime(int i) {
    if (voiceHints.list.isEmpty()) {
      return 0f;
    }
    if (i < voiceHints.list.size()) {
      return voiceHints.list.get(i).getTime();
    }
    if (nodes.isEmpty()) {
      return 0f;
    }
    return nodes.get(nodes.size() - 1).getTime();
  }


  private MessageData startSection(OsmPathElement element, OsmPathElement root) {
    OsmPathElement e = element;
    int cnt = 0;
    while (e != null && e.origin != null) {
      if (e.origin.getILat() == root.getILat() && e.origin.getILon() == root.getILon()) {
        return e.message;
      }
      e = e.origin;
      if (cnt++ == 1000000) {
        throw new IllegalArgumentException("ups: " + root + "->" + element);
      }
    }
    return null;
  }
}
