package btools.mapaccess;
import java.io.*;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import btools.statcoding.BitInputStream;
import btools.statcoding.BitOutputStream;
import btools.statcoding.Crc64;
import btools.statcoding.PrefixedBitInputStream;
import btools.statcoding.PrefixedBitOutputStream;
import btools.statcoding.codecs.AdaptiveDiffDecoder;
import btools.statcoding.codecs.AdaptiveDiffEncoder;
/**
 * GraphFile represents a large square of a Graph, typically a 5*5 degree area.
 * The class is responsible for converting the data between:
 * <ul>
 * <li>the file format (which is a compact, statistically encoded, serialized representation)
 * <li>the runtime-representation (a weaved graph of GraphNode's)
 * </ul>
 * <p>
 * File layout:
 * <ol>
 * <li>the header: magic word, position/size of the tile index, then a versioned block (PrefixedBitOutputStream) with geometry
 * (iLonBase, iLatBase, divisor, tileSize), map-snapshot-time, lookup major/minor version)
 * Fields may be appended to the versioned block in later minor versions.
 * <li>the tiles, each followed by a CRC</li>
 * <li>the tile index, followed by a CRC</li>
 * </ol>
 */
public final class GraphFile {
  private static final int MAGIC = 0x52443502; // "RD5" + format generation
  private static final long HEADER_MAJOR_VERSION = 1;
  private static final long HEADER_MINOR_VERSION = 1;
  private final File file;
  private RandomAccessFile is;
  private long[] tileIndex;
  private final BitSet tileDecoded = new BitSet();
  private int iLonBase;
  private int iLatBase;
  private int divisor;
  private int tileSize;

  /** upper bound for the tiles per axis (the tile index has divisor^2 entries) */
  public static final int MAX_DIVISOR = 4096;
  /** upper bound for the tile size: tile-local coordinates are interleaved into a positive 63-bit long,
   * so 2^30 is safely within range. The former 16-bit limit does not apply anymore. */
  public static final int MAX_TILE_SIZE = 1 << 30;

  /**
   * @return the tile size in micro-degrees (edge tiles may be smaller if the file extent is not a multiple)
   */
  public int getTileSize() {
    return tileSize;
  }

  static void validateGeometry(int divisor, int tileSize) {
    if (divisor <= 0 || divisor > MAX_DIVISOR || tileSize <= 0 || tileSize > MAX_TILE_SIZE) {
      throw new IllegalArgumentException("invalid tile geometry: divisor=" + divisor + " tileSize=" + tileSize);
    }
  }
  // header placeholders, not yet used
  private long mapSnapshotTime;
  private int lookupMajorVersion;
  private int lookupMinorVersion;
  /**
   * @return the map snapshot time stored in the file header (reserved, not yet used)
   */
  public long getMapSnapshotTime() {
    return mapSnapshotTime;
  }
  /**
   * @param mapSnapshotTime the map snapshot time to store in the header when creating a file
   */
  public void setMapSnapshotTime(long mapSnapshotTime) {
    this.mapSnapshotTime = mapSnapshotTime;
  }
  /**
   * @return the major version of the lookup data stored in the file header (reserved, not yet used)
   */
  public int getLookupMajorVersion() {
    return lookupMajorVersion;
  }
  /**
   * @return the minor version of the lookup data stored in the file header (reserved, not yet used)
   */
  public int getLookupMinorVersion() {
    return lookupMinorVersion;
  }
  /**
   * @param major the major lookup version to store in the header when creating a file
   * @param minor the minor lookup version to store in the header when creating a file
   */
  public void setLookupVersion(int major, int minor) {
    this.lookupMajorVersion = major;
    this.lookupMinorVersion = minor;
  }
  private void writeHeader(BitOutputStream bos) throws IOException {
    try (PrefixedBitOutputStream pos = new PrefixedBitOutputStream(bos, HEADER_MAJOR_VERSION, HEADER_MINOR_VERSION)) {
      pos.writeInt(iLonBase);
      pos.writeInt(iLatBase);
      pos.writeInt(divisor);
      pos.writeInt(tileSize);
      pos.writeLong(mapSnapshotTime);
      pos.writeInt(lookupMajorVersion);
      pos.writeInt(lookupMinorVersion);
    }
  }
  /**
   * Reads the header from the given stream.
   */
  private void readHeader(BitInputStream bis) throws IOException {
    // throws if the major version is newer than we know
    PrefixedBitInputStream pis = new PrefixedBitInputStream(bis, HEADER_MAJOR_VERSION);
    iLonBase = pis.readInt();
    iLatBase = pis.readInt();
    int div = pis.readInt();
    int tile = pis.readInt();
    mapSnapshotTime = pis.readLong();
    lookupMajorVersion = pis.readInt();
    lookupMinorVersion = pis.readInt();
    try {
      validateGeometry(div, tile);
    } catch (IllegalArgumentException e) {
      throw new IOException(e.getMessage() + " in " + file, e);
    }
    divisor = div;
    tileSize = tile;
  }

  /**
   * @param file the data file to read or to create
   */
  public GraphFile(File file) {
    this.file = file;
  }
  /**
   * @param lon the longitude of the south-west corner in degrees (-180..179)
   * @param lat the latitude of the south-west corner in degrees (-90..89)
   * @return the base name of the file for that corner, e.g. "E5_N45" or "W10_S20"
   */
  public static String getBaseName( int lon, int lat ) {
    String slon = lon < 0 ? "W" + (-lon) : "E" + lon;
    String slat = lat < 0 ? "S" + (-lat) : "N" + lat;
    return slon + "_" + slat;
  }
  /**
   * Opens the file for reading, parses the header and the tile index
   *
   * @throws IOException if the file cannot be read or the header or the tile index is invalid
   * @throws IllegalArgumentException if the file is not a BRouter data file
   */
  public void openForReading() throws IOException {
    long tileIndexStart;
    int tileIndexSize;
    try (BitInputStream bis = new BitInputStream(new BufferedInputStream(new FileInputStream(file)))) {
      if (bis.readInt() != MAGIC) {
        throw new IllegalArgumentException("this is not a BRouter data file");
      }
      tileIndexStart = bis.readLong();
      tileIndexSize = bis.readInt();
      readHeader(bis);
    }
    is = new RandomAccessFile(file, "r");
    int nCaches = divisor * divisor;
    tileIndex = new long[nCaches + 1];
    byte[] ab = getDataFromFile(tileIndexStart, tileIndexSize, "index-data");
    try (BitInputStream bis = new BitInputStream(ab)) {
      AdaptiveDiffDecoder diffDecoder = new AdaptiveDiffDecoder(bis);
      long p0 = 0L;
      for (int i = 0; i <= nCaches; i++) {
        p0 = tileIndex[i] = p0 + diffDecoder.decode();
      }
    }
  }

  /**
   * creates a new datafile  with the given list of nodes. The nodes must be within the bounds of this GraphFile (iLonBase, iLatBase).
   * The nodes are sorted into tiles and each tile is encoded separately. The header is written first, with a placeholder
   * for the tile index position, which is filled in (header rewritten in place) at the end of the file creation.
   * @param nodes the list of nodes to write
   * @param iLonBase the integer longitude of the south-west corner of the file
   * @param iLatBase the integer latitude of the south-west corner of the file
   * @param degrees the extent of the file in degrees (in both directions, starting at iLonBase/iLatBase)
   * @param divisor the number of tiles per axis; the tile size is extent/divisor, rounded up,
   *                so the last row/column of tiles may be smaller
   * @throws IOException if an I/O error occurs
   * @throws IllegalArgumentException if the geometry is invalid or a node is out of the bounds of the file
   */
  public void createWithNodes(List<GraphNode> nodes, int iLonBase, int iLatBase, int degrees, int divisor) throws IOException {
    if (degrees <= 0 || degrees > 360) {
      throw new IllegalArgumentException("invalid degrees: " + degrees);
    }
    int extent = degrees * 1000000;
    if (divisor <= 0) {
      throw new IllegalArgumentException("invalid divisor: " + divisor);
    }
    int tile = (int) Math.min(Integer.MAX_VALUE, ((long) extent + divisor - 1) / divisor);
    validateGeometry(divisor, tile);
    this.iLonBase = iLonBase;
    this.iLatBase = iLatBase;
    this.divisor = divisor;
    this.tileSize = tile;
    int nTiles = divisor * divisor;
    // sort the nodes in sub-lists for the tiles...
    List<ArrayList<GraphNode>> subs = new ArrayList<>(nTiles);
    for (int i = 0; i < nTiles; i++) {
      subs.add(null);
    }
    for (GraphNode n : nodes) {
      if ( n.iLon < iLonBase || n.iLon >= iLonBase + extent || n.iLat < iLatBase ||  n.iLat >= iLatBase + extent ) {
        throw new IllegalArgumentException("node " + n + " is out of bounds for this GraphFile");
      }
      int subLonIdx = (n.iLon - iLonBase) / tileSize;
      int subLatIdx = (n.iLat - iLatBase) / tileSize;
      int si = subLatIdx * divisor + subLonIdx;
      if ( subs.get(si) == null ) {
        subs.set(si, new ArrayList<>());
      }
      subs.get(si).add(n);
    }
    for( ArrayList<GraphNode> sub : subs) {
      if (sub != null) {
        sub.trimToSize();
      }
    }
    tileIndex= new long[nTiles + 1];
    long tileIndexStart;
    int tileIndexSize;
    // ... and write them to a file
    try (BitOutputStream bos = new BitOutputStream(new BufferedOutputStream(new FileOutputStream(file)))) {
      bos.writeInt(MAGIC);
      bos.writeLong(0L); // dummy, replaced later with the real tile index position
      bos.writeInt(0);
      bos.startCRC();
      writeHeader(bos);
      bos.writeLong(bos.finishCRC());
      tileIndex[0] = bos.getBitPosition() >> 3;
      for (int si = 0; si < nTiles; si++) {
        List<GraphNode> subList = subs.get(si);
        if (subList != null && !subList.isEmpty()) {
          GraphNode n0 = subList.get(0);
          int lonBase = n0.iLon - (n0.iLon - iLonBase) % tileSize;
          int latBase = n0.iLat - (n0.iLat - iLatBase) % tileSize;
          bos.startCRC();
          new GraphTile(lonBase, latBase).encodeTile(subList, bos);
          bos.writeLong(bos.finishCRC());
        }
        tileIndex[si + 1] = bos.getBitPosition() >> 3;
      }
      tileIndexStart = bos.getBitPosition() >> 3;
      bos.startCRC();
      AdaptiveDiffEncoder diffEncoder = new AdaptiveDiffEncoder(bos);
      long p0 = 0L;
      for (long tilePos : tileIndex) {
        diffEncoder.encode(tilePos - p0);
        p0 = tilePos;
      }
      bos.writeLong(bos.finishCRC());
      tileIndexSize = (int)((bos.getBitPosition() >> 3) - tileIndexStart);
    }
    // rewrite the header in place, now with the real tile index position
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (BitOutputStream hos = new BitOutputStream(baos)) {
      writeHeader(hos);
    }
    // reopen random access to the tile index location
    try (RandomAccessFile ra = new RandomAccessFile(file, "rw")) {
      ra.writeInt(MAGIC);
      ra.writeLong(tileIndexStart);
      ra.writeInt(tileIndexSize);
    }
  }

  private byte[] getDataFromFile(long startPos, int size, String crcMessage ) throws IOException {
    byte[] ab = new byte[size];
    is.seek(startPos);
    is.readFully(ab, 0, size);
    checkCrc( ab, size, crcMessage );
    return ab;
  }

  private void checkCrc( byte[] ab, int size, String crcMessage ) throws IOException {
    if ( crcMessage != null ) {
      long crcData = Crc64.crc(ab, 0, size - 8);
      long crcFooter = new DataInputStream(new ByteArrayInputStream(ab, size - 8, 8)).readLong();
      if (crcData != crcFooter) {
        throw new IOException( "crc-mismatch in " + crcMessage );
      }
    }
  }

  /**
   * Decodes the tile containing the given position into the graph, unless this was already done.
   *
   * @param template                a node providing the position
   * @param wayDescriptionValidator validator deciding which ways are routable, may be null for no validation
   * @param waypointMatcher         optional matcher fed with the geometry of the tile, may be null
   * @param hollowNodes             global map of known hollow nodes, maintaining object identity across tiles
   * @throws IllegalArgumentException if the position is outside of this file
   * @throws IOException              if the tile cannot be read or is corrupt
   */
  public void checkDecodeTile(GraphNode template, WayDescriptionValidator wayDescriptionValidator, WaypointMatcher waypointMatcher, Map<Long, GraphNode> hollowNodes)
    throws Exception {
    int lonIdx = (template.iLon-iLonBase) / tileSize;
    int latIdx = (template.iLat-iLatBase) / tileSize;
    if (lonIdx < 0 || lonIdx >= divisor || latIdx < 0 || latIdx >= divisor) {
      throw new IllegalArgumentException("position " + template + " is outside of " + file);
    }
    int subIdx = latIdx * divisor + lonIdx;
    if ( !tileDecoded.get(subIdx) ) {
      int lonBase = lonIdx * tileSize + iLonBase;
      int latBase = latIdx * tileSize + iLatBase;
      decodeTileForIndex(subIdx, lonBase, latBase, wayDescriptionValidator, waypointMatcher, hollowNodes);
      tileDecoded.set(subIdx);
    }
  }

  private void decodeTileForIndex(int tileIdx, int lonBase, int latBase, WayDescriptionValidator wayDescriptionValidator,
                                 WaypointMatcher waypointMatcher, Map<Long, GraphNode> hollowNodes) throws IOException {
    long startPos = tileIndex[tileIdx];
    long endPos = tileIndex[tileIdx+1];
    long sizeLong = endPos-startPos;
    if (sizeLong < 0L || sizeLong > Integer.MAX_VALUE) {
      throw new IllegalArgumentException( "invalid tile size: " + sizeLong );
    }
    int size = (int)sizeLong;
    if (size == 0) {
      return;
    }
    byte[] ab = getDataFromFile(startPos, size, null);
    int decodedBytes = 0;
    try {
      decodedBytes = new GraphTile(lonBase,latBase).decodeTile(ab, wayDescriptionValidator, waypointMatcher, hollowNodes);
    } finally {
      if (decodedBytes != size - 8) {
        checkCrc( ab, size, "tile-data" );
      }
    }
  }

  /**
   * Reset this GraphFile to the state after
   * is was opened (index decoded, but no tile yet)
   */
  void clean() {
    tileDecoded.clear();
  }
  /**
   * Close the underlying file handle
   *
   * @throws IOException if closing fails
   */
  public void close() throws IOException {
    is.close();
  }

  /**
   * Speed test: decodes all tiles of a file, without validator and matcher.
   * Usage: GraphFile E5_N45.rd5 [repetitions]
   * With repetitions &gt; 1 the first runs serve as HotSpot warm-up; timing is printed per run.
   *
   * @param args the data file name (E5_N45.rd5 style, which defines the position) and optionally the number of repetitions
   * @throws Exception if the file cannot be read
   */
  public static void main(String[] args) throws Exception {
    File f = new File(args[0]);
    int repetitions = args.length > 1 ? Integer.parseInt(args[1]) : 1;
    if (repetitions < 1) {
      throw new IllegalArgumentException("repetitions must be >= 1");
    }
    String name = f.getName();
    name = name.substring(0, name.lastIndexOf('.'));
    String[] parts = name.split("_");
    int lonDeg = (parts[0].charAt(0) == 'W' ? -1 : 1) * Integer.parseInt(parts[0].substring(1));
    int latDeg = (parts[1].charAt(0) == 'S' ? -1 : 1) * Integer.parseInt(parts[1].substring(1));
    int iLonBase = (lonDeg + 180) * 1000000;
    int iLatBase = (latDeg + 90) * 1000000;

    GraphFile gf = new GraphFile(f);
    gf.openForReading();
    try {
      int nTiles = gf.divisor * gf.divisor;
      for (int rep = 1; rep <= repetitions; rep++) {
        long t0 = System.nanoTime();
        for (int idx = 0; idx < nTiles; idx++) {
          int lonBase = (idx % gf.divisor) * gf.tileSize + iLonBase;
          int latBase = (idx / gf.divisor) * gf.tileSize + iLatBase;
          gf.decodeTileForIndex(idx, lonBase, latBase, null, null, new HashMap<>());
        }
        long dt = System.nanoTime() - t0;
        System.out.println("run " + rep + "/" + repetitions + ": decoded " + nTiles + " tiles in "
          + dt / 1000000 + " ms (" + dt / nTiles / 1000 + " us/tile)");
      }
    } finally {
      gf.close();
    }
  }
}
