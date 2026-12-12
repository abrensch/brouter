package btools.mapaccess;
import java.io.*;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

import btools.statcoding.BitInputStream;
import btools.statcoding.BitOutputStream;
import btools.statcoding.Crc64;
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
 * <li>the header: magic word and header size (fixed-width), then the body (position/size of the tile index,
 * geometry (iLonBase, iLatBase, extent, divisor), meta data), followed by a CRC over the whole header.
 * It is written twice: first with dummy tile index data, finally (same size) with the real values.
 * <li>the tiles, each followed by a CRC</li>
 * <li>the tile index, followed by a CRC</li>
 * </ol>
 */
public final class GraphFile {
  private static final int MAGIC = 0x52443503; // "RD5" + format generation
  private final File file;
  private RandomAccessFile is;
  private long[] tileIndex;
  private final BitSet tileDecoded = new BitSet();
  private int iLonBase;
  private int iLatBase;
  private int divisor;
  private int tileSize;
  private int extent;

  // any metadata the producer wants to write into the file header
  private Map<String,String> metaData;

  /** upper bound for the tiles per axis (the tile index has divisor^2 entries) */
  public static final int MAX_DIVISOR = 4096;

  /** upper bound for the tile size is one world one tile */
  public static final int MAX_TILE_SIZE = 360000000;

  /**
   * @return the tile size in micro-degrees (edge tiles may be smaller if the file extent is not a multiple)
   */
  public int getTileSize() {
    return tileSize;
  }

  public void setMetaData( Map<String, String> metaData )
  {
    this.metaData = metaData;
  }

  public Map<String, String> getMetaData() {
    return metaData;
  }

  /**
   * Validates the geometry and, only if valid, stores it in the member variables.
   *
   * @throws IllegalArgumentException if the geometry is invalid
   */
  private void validateGeometry(int iLonBase, int iLatBase, long extent, int divisor) {

    // a non-positive tile size (from invalid degrees or divisor) is rejected
    int tileSize = extent > 0L && extent <= 360000000L && divisor > 0 ? (int) ((extent + divisor - 1) / divisor) : 0;

    if (divisor <= 0 || divisor > MAX_DIVISOR || tileSize <= 0 || tileSize > MAX_TILE_SIZE) {
      throw new IllegalArgumentException("invalid tile geometry: divisor=" + divisor + " tileSize=" + tileSize);
    }
    this.iLonBase = iLonBase;
    this.iLatBase = iLatBase;
    this.divisor = divisor;
    this.tileSize = tileSize;
    this.extent = (int)extent;
  }

  /** upper bound for the header size, to reject corrupt files early */
  private static final int MAX_HEADER_SIZE = 1 << 24;

  /**
   * Creates the header: magic word and total header size (both fixed-width, at the very start),
   * followed by the body (tile index position/size, geometry, meta data) and a CRC over everything before it.
   * The size does not depend on the tile index position/size (fixed-width fields), so the header
   * can first be written with dummy values and later be replaced by the final one.
   */
  private byte[] writeHeader(long tileIndexStart, int tileIndexSize) throws IOException {
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (BitOutputStream bos = new BitOutputStream(baos)) {
      bos.startCRC();
      bos.writeLong(tileIndexStart);
      bos.writeInt(tileIndexSize);
      bos.writeInt(iLonBase);
      bos.writeInt(iLatBase);
      bos.writeInt(extent);
      bos.writeInt(divisor);

      TreeMap<String,String> meta = new TreeMap<>();
      if ( metaData != null ) {
        meta.putAll( metaData );
      }
      bos.encodeVarBytes(meta.size());
      for (Map.Entry<String, String> entry : meta.entrySet()) {
        bos.writeUTF(entry.getKey());
        bos.writeUTF(entry.getValue());
      }
      bos.writeLong(bos.finishCRC());
    }
    return baos.toByteArray();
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
    is = new RandomAccessFile(file, "r");
    try
    {
      if (is.readInt() != MAGIC) {
        throw new IllegalArgumentException("this is not a graph data file");
      }
      int headerSize = is.readInt();
      if (headerSize < 16 || headerSize > MAX_HEADER_SIZE) {
        throw new IOException("invalid header size in " + file);
      }
      byte[] headerData = getDataFromFile( 8, headerSize, "header-data" );

      long tileIndexStart;
      int tileIndexSize;
      try ( BitInputStream bis = new BitInputStream(new ByteArrayInputStream(headerData))) {
        tileIndexStart = bis.readLong();
        tileIndexSize = bis.readInt();
        int lonBase = bis.readInt();
        int latBase = bis.readInt();
        long extent = bis.readInt();
        int divisor = bis.readInt();

        long metaSize = bis.decodeVarBytes();
        metaData = new TreeMap<>();
        for (long i = 0; i < metaSize; i++) {
          metaData.put( bis.readUTF(), bis.readUTF() );
        }
        validateGeometry(lonBase, latBase, extent, divisor);
      }

      int nTiles = divisor * divisor;
      long[] index = new long[nTiles + 1];
      byte[] ab = getDataFromFile( tileIndexStart, tileIndexSize, "index-data" );
      try ( BitInputStream bis = new BitInputStream( ab ) )
      {
        AdaptiveDiffDecoder diffDecoder = new AdaptiveDiffDecoder( bis );
        long p0 = 0L;
        for ( int i = 0; i <= nTiles; i++ )
        {
          p0 = index[i] = p0 + diffDecoder.decode();
        }
      }
      this.tileIndex = index;
    }
    finally {
      if ( tileIndex == null )
      {
        is.close();
      }
    }

  }

  /**
   * creates a new datafile  with the given list of nodes. The nodes must be within the bounds of this GraphFile (iLonBase, iLatBase).
   * The nodes are sorted into tiles and each tile is encoded separately. The header is written first, with a placeholder
   * for the tile index position, which is filled in at the end of the file creation.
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
    validateGeometry(iLonBase, iLatBase, degrees*1000000L, divisor);
    int nTiles = divisor * divisor;
    // sort the nodes into per-tile lists...
    List<ArrayList<GraphNode>> tileNodes = new ArrayList<>(nTiles);
    for (int i = 0; i < nTiles; i++) {
      tileNodes.add(null);
    }
    for (GraphNode n : nodes) {
      if ( n.iLon < iLonBase || n.iLon >= iLonBase + extent || n.iLat < iLatBase ||  n.iLat >= iLatBase + extent ) {
        throw new IllegalArgumentException("node " + n + " is out of bounds for this GraphFile");
      }
      int lonIdx = (n.iLon - iLonBase) / tileSize;
      int latIdx = (n.iLat - iLatBase) / tileSize;
      int tileIdx = latIdx * divisor + lonIdx;
      if ( tileNodes.get(tileIdx) == null ) {
        tileNodes.set(tileIdx, new ArrayList<>());
      }
      tileNodes.get(tileIdx).add(n);
    }
    for( ArrayList<GraphNode> nodesOfTile : tileNodes) {
      if (nodesOfTile != null) {
        nodesOfTile.trimToSize();
      }
    }
    tileIndex= new long[nTiles + 1];
    long tileIndexStart;
    int tileIndexSize;
    int headerSize;
    // ... and write them to a file
    try (BitOutputStream bos = new BitOutputStream(new BufferedOutputStream(new FileOutputStream(file)))) {
      // dummy tile index position/size, the header is replaced at the end
      bos.writeInt(MAGIC);
      bos.writeInt(0); // dummy header size
      byte[] dummyHeader = writeHeader(0L, 0);
      headerSize = dummyHeader.length;
      if (headerSize < 16 || headerSize > MAX_HEADER_SIZE) {
        throw new IOException("invalid header size in " + file);
      }

      bos.write(dummyHeader);

      tileIndex[0] = headerSize+8;
      for (int tileIdx = 0; tileIdx < nTiles; tileIdx++) {
        List<GraphNode> nodesOfTile = tileNodes.get(tileIdx);
        if (nodesOfTile != null && !nodesOfTile.isEmpty()) {
          GraphNode n0 = nodesOfTile.get(0);
          int lonBase = n0.iLon - (n0.iLon - iLonBase) % tileSize;
          int latBase = n0.iLat - (n0.iLat - iLatBase) % tileSize;
          bos.startCRC();
          new GraphTile(lonBase, latBase).encodeTile(nodesOfTile, bos);
          bos.writeLong(bos.finishCRC());
        }
        tileIndex[tileIdx + 1] = bos.getBitPosition() >> 3;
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
    // reopen random access to replace the header
    byte[] header = writeHeader(tileIndexStart, tileIndexSize);
    if (header.length != headerSize) {
      throw new IllegalStateException("header size changed: " + headerSize + " -> " + header.length);
    }
    try (RandomAccessFile ra = new RandomAccessFile(file, "rw")) {
      ra.writeInt(MAGIC);
      ra.writeInt(headerSize); // real header size
      ra.write(header); // header with correct tile index data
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
    int tileIdx = latIdx * divisor + lonIdx;
    if ( !tileDecoded.get(tileIdx) ) {
      int lonBase = lonIdx * tileSize + iLonBase;
      int latBase = latIdx * tileSize + iLatBase;
      decodeTileForIndex(tileIdx, lonBase, latBase, wayDescriptionValidator, waypointMatcher, hollowNodes);
      tileDecoded.set(tileIdx);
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
}
