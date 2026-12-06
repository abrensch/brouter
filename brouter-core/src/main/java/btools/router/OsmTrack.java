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


  /**
   * Mutable long wrapper, used as map key. A single instance (probeKey)
   * is reused for lookups to avoid allocations.
   */
  private static final class LongKey {
    long id;

    LongKey(long id) {
      this.id = id;
    }

    @Override
    public boolean equals(Object o) {
      return o instanceof LongKey && ((LongKey) o).id == id;
    }

    @Override
    public int hashCode() {
      return Long.hashCode(id);
    }
  }

  private final LongKey probeKey = new LongKey(0);

  // values are either a single OsmPathElement or a List<OsmPathElement>
  private final Map<LongKey, Object> nodesMap = new HashMap<>();

  private final Map<LongKey, Object> detourMap = new HashMap<>();

  @SuppressWarnings("unchecked")
  private void putElement(Map<LongKey, Object> map, long id, OsmPathElement e) {
    probeKey.id = id;
    Object o = map.get(probeKey);
    if (o == null) {
      map.put(new LongKey(id), e);
    } else if (o instanceof List) {
      ((List<OsmPathElement>) o).add(e);
    } else {
      List<OsmPathElement> list = new ArrayList<>(2);
      list.add((OsmPathElement) o);
      list.add(e);
      map.put(probeKey, list); // key already present, probeKey is not stored
    }
  }

  public void addNode(OsmPathElement node) {
    mutableNodes.add(0, node);
    putElement(nodesMap, node.getIdFromPos(), node);
  }

  public void appendNode(OsmPathElement node) {
    mutableNodes.add(node);
    putElement(nodesMap, node.getIdFromPos(), node);
  }

  public void registerDetourForId(long id, OsmPathElement detour) {
    putElement(detourMap, id, detour);
  }

  public void copyDetours(OsmTrack source) {
    detourMap.clear();
    detourMap.putAll(source.detourMap);
  }

  public void addDetours(OsmTrack source) {
    for (Map.Entry<LongKey, Object> entry : source.detourMap.entrySet()) {
      LongKey key = entry.getKey();
      if (!detourMap.containsKey(key) && source.nodesMap.containsKey(key)) {
        detourMap.put(key, entry.getValue());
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
    probeKey.id = node.getIdFromPos();
    return nodesMap.containsKey(probeKey);
  }

  public OsmPathElement getLink(long n1, long n2) {
    probeKey.id = n2;
    Object o = nodesMap.get(probeKey);
    if (o == null) {
      return null;
    }
    if (o instanceof OsmPathElement) {
      return isLink((OsmPathElement) o, n1) ? (OsmPathElement) o : null;
    }
    for (Object e : (List<?>) o) {
      if (isLink((OsmPathElement) e, n1)) {
        return (OsmPathElement) e;
      }
    }
    return null;
  }

  private static boolean isLink(OsmPathElement node, long n1) {
    OsmPathElement e1 = node.origin;
    return e1 != null && e1.getIdFromPos() == n1;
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
        if (nodeNr >= 0) {
          probeKey.id = node.origin.getIdFromPos();
          Object detours = detourMap.get(probeKey);
          if (detours instanceof OsmPathElement) {
            input.addBadWay(startSection((OsmPathElement) detours, node.origin));
          } else if (detours != null) {
            for (Object e : (List<?>) detours) {
              input.addBadWay(startSection((OsmPathElement) e, node.origin));
            }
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
