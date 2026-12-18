---
parent: Using BRouter
---

# Download Routing Segments

Routing data files are organised as 5\*5 degree files, with the filename
containing the south-west corner of the square, which means:

- You want to route near West48/North37 -> you need `W50_N35.rd5`
- You want to route near East7/North47 -> you need `E5_N45.rd5`

These data files, called _segments_ across BRouter, are generated from
[OpenStreetMap](https://www.openstreetmap.org/) data and stored in a custom
binary format (rd5) for improved efficiency of BRouter routing.

## Download them from brouter.de

### Note:

```
We offer no guarantee for this service.
Changes are possible at any time,
for example to the IP address, the domain, the version number for lookups.dat, or ...
```

Segments files from the whole planet are generated weekly at
[https://brouter.de/brouter/segments4/](http://brouter.de/brouter/segments4/).

You can download one or more segments files, covering the area of the planet
your want to route, into the `segments4` directory.


# NEW (from 2026-Dec)

From now, especially for sites that refresh the RD5 daily, a new SYNC function is available and should be used instead a full download:

- The SYNC version only download the changes done since the last download (or sync), the data transferred is highly reduced.
- The changes are only available for the last 9 days: If your RD5 are older, a full download will be automatically started

In other words: the sync version optimally works when the refresh is done at least each 9 days)


It is highly recommended to use the synchronization client for downloading.
Get it from the [release page](https://github.com/abrensch/brouter/releases/).

Single files: The lookups.dat file is checked; when downloading multiple files, this can be ignored in the other steps.
```
> java  -jar brouter-sync.jar ./segments4 ./profiles2 W20_N30
> java  -DignoreCheckProfile=true -jar brouter-sync.jar ./segments4 ./profiles2 E5_N45
> java  -DignoreCheckProfile=true -jar brouter-sync.jar ./segments4 ./profiles2 E10_N45
....
```

All files from the local segment folder
```
> java -jar brouter-sync.jar ./segments4 ./profiles2 all
```

