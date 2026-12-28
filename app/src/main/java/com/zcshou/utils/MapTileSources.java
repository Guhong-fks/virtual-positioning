package com.zcshou.utils;

import org.osmdroid.tileprovider.tilesource.ITileSource;
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.MapTileIndex;

public final class MapTileSources {
    public static final int LAYER_GAODE_NORMAL = 0;
    public static final int LAYER_GAODE_SATELLITE = 1;
    public static final int LAYER_OSM_STANDARD = 2;

    private MapTileSources() {}

    public static final OnlineTileSourceBase GAODE_NORMAL = new OnlineTileSourceBase(
            "GaodeNormal",
            3,
            18,
            256,
            ".png",
            new String[]{
                    "https://webrd01.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8",
                    "https://webrd02.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8",
                    "https://webrd03.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8",
                    "https://webrd04.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8"
            }
    ) {
        @Override
        public String getTileURLString(long pMapTileIndex) {
            return getBaseUrl()
                    + "&x=" + MapTileIndex.getX(pMapTileIndex)
                    + "&y=" + MapTileIndex.getY(pMapTileIndex)
                    + "&z=" + MapTileIndex.getZoom(pMapTileIndex);
        }
    };

    public static final OnlineTileSourceBase GAODE_SATELLITE = new OnlineTileSourceBase(
            "GaodeSatellite",
            3,
            18,
            256,
            ".jpg",
            new String[]{
                    "https://webst01.is.autonavi.com/appmaptile?style=6",
                    "https://webst02.is.autonavi.com/appmaptile?style=6",
                    "https://webst03.is.autonavi.com/appmaptile?style=6",
                    "https://webst04.is.autonavi.com/appmaptile?style=6"
            }
    ) {
        @Override
        public String getTileURLString(long pMapTileIndex) {
            return getBaseUrl()
                    + "&x=" + MapTileIndex.getX(pMapTileIndex)
                    + "&y=" + MapTileIndex.getY(pMapTileIndex)
                    + "&z=" + MapTileIndex.getZoom(pMapTileIndex);
        }
    };

    public static final ITileSource OSM_STANDARD = TileSourceFactory.MAPNIK;

    public static ITileSource getTileSource(int layer) {
        if (layer == LAYER_GAODE_SATELLITE) return GAODE_SATELLITE;
        if (layer == LAYER_OSM_STANDARD) return OSM_STANDARD;
        return GAODE_NORMAL;
    }

    public static boolean isGcj02Layer(int layer) {
        return layer == LAYER_GAODE_NORMAL || layer == LAYER_GAODE_SATELLITE;
    }

    public static String getLayerName(int layer) {
        if (layer == LAYER_GAODE_SATELLITE) return "高德卫星图";
        if (layer == LAYER_OSM_STANDARD) return "OSM 标准图 (海外)";
        return "高德标准图";
    }
}
