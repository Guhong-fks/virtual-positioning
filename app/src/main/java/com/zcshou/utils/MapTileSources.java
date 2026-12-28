package com.zcshou.utils;

import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase;
import org.osmdroid.util.MapTileIndex;

public final class MapTileSources {
    private MapTileSources() {}

    /**
     * 高德在线矢量标准图（中文路网清晰，无需 API Key，GCJ-02 坐标系）
     */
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

    /**
     * 高德在线卫星影像图（无需 API Key，GCJ-02 坐标系）
     */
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
}
