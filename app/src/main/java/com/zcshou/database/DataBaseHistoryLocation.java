package com.zcshou.database;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.elvishew.xlog.XLog;

import java.util.ArrayList;
import java.util.List;

public class DataBaseHistoryLocation extends SQLiteOpenHelper {
    public static final String TABLE_NAME = "HistoryLocation";
    public static final String DB_COLUMN_ID = "DB_COLUMN_ID";
    public static final String DB_COLUMN_LOCATION = "DB_COLUMN_LOCATION";
    public static final String DB_COLUMN_LONGITUDE_WGS84 = "DB_COLUMN_LONGITUDE_WGS84";
    public static final String DB_COLUMN_LATITUDE_WGS84 = "DB_COLUMN_LATITUDE_WGS84";
    public static final String DB_COLUMN_TIMESTAMP = "DB_COLUMN_TIMESTAMP";
    public static final String DB_COLUMN_LONGITUDE_CUSTOM = "DB_COLUMN_LONGITUDE_CUSTOM";
    public static final String DB_COLUMN_LATITUDE_CUSTOM = "DB_COLUMN_LATITUDE_CUSTOM";
    public static final String DB_COLUMN_FAVORITE = "DB_COLUMN_FAVORITE";
    public static final String DB_COLUMN_PINNED = "DB_COLUMN_PINNED";
    public static final String DB_COLUMN_GROUP = "DB_COLUMN_GROUP";

    private static final int DB_VERSION = 2;
    private static final String DB_NAME = "HistoryLocation.db";
    private static final String CREATE_TABLE = "create table if not exists " + TABLE_NAME +
            " (DB_COLUMN_ID INTEGER PRIMARY KEY AUTOINCREMENT, DB_COLUMN_LOCATION TEXT, " +
            "DB_COLUMN_LONGITUDE_WGS84 TEXT NOT NULL, DB_COLUMN_LATITUDE_WGS84 TEXT NOT NULL, " +
            "DB_COLUMN_TIMESTAMP BIGINT NOT NULL, DB_COLUMN_LONGITUDE_CUSTOM TEXT NOT NULL, " +
            "DB_COLUMN_LATITUDE_CUSTOM TEXT NOT NULL, " +
            "DB_COLUMN_FAVORITE INTEGER NOT NULL DEFAULT 0, " +
            "DB_COLUMN_PINNED INTEGER NOT NULL DEFAULT 0, " +
            "DB_COLUMN_GROUP TEXT NOT NULL DEFAULT '')";

    public DataBaseHistoryLocation(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase sqLiteDatabase) {
        sqLiteDatabase.execSQL(CREATE_TABLE);
    }

    @Override
    public void onUpgrade(SQLiteDatabase sqLiteDatabase, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            try {
                sqLiteDatabase.execSQL("ALTER TABLE " + TABLE_NAME + " ADD COLUMN " + DB_COLUMN_FAVORITE + " INTEGER NOT NULL DEFAULT 0");
            } catch (Exception ignored) {}
            try {
                sqLiteDatabase.execSQL("ALTER TABLE " + TABLE_NAME + " ADD COLUMN " + DB_COLUMN_PINNED + " INTEGER NOT NULL DEFAULT 0");
            } catch (Exception ignored) {}
            try {
                sqLiteDatabase.execSQL("ALTER TABLE " + TABLE_NAME + " ADD COLUMN " + DB_COLUMN_GROUP + " TEXT NOT NULL DEFAULT ''");
            } catch (Exception ignored) {}
        }
    }

    // 保存选择的位置（保留已有收藏/置顶/分组属性）
    public static void saveHistoryLocation(SQLiteDatabase sqLiteDatabase, ContentValues contentValues) {
        try {
            String longitudeWgs84 = contentValues.getAsString(DB_COLUMN_LONGITUDE_WGS84);
            String latitudeWgs84 = contentValues.getAsString(DB_COLUMN_LATITUDE_WGS84);
            int fav = 0;
            int pinned = 0;
            String group = "";
            try (Cursor c = sqLiteDatabase.query(
                    TABLE_NAME,
                    new String[]{DB_COLUMN_FAVORITE, DB_COLUMN_PINNED, DB_COLUMN_GROUP},
                    DB_COLUMN_LONGITUDE_WGS84 + " = ? AND " + DB_COLUMN_LATITUDE_WGS84 + " = ?",
                    new String[]{longitudeWgs84, latitudeWgs84},
                    null, null, null
            )) {
                if (c.moveToFirst()) {
                    fav = c.getInt(0);
                    pinned = c.getInt(1);
                    group = c.getString(2);
                }
            }
            sqLiteDatabase.delete(TABLE_NAME,
                    DB_COLUMN_LONGITUDE_WGS84 + " = ? AND " +
                            DB_COLUMN_LATITUDE_WGS84 + " = ?",
                    new String[]{longitudeWgs84, latitudeWgs84});
            if (!contentValues.containsKey(DB_COLUMN_FAVORITE)) {
                contentValues.put(DB_COLUMN_FAVORITE, fav);
            }
            if (!contentValues.containsKey(DB_COLUMN_PINNED)) {
                contentValues.put(DB_COLUMN_PINNED, pinned);
            }
            if (!contentValues.containsKey(DB_COLUMN_GROUP)) {
                contentValues.put(DB_COLUMN_GROUP, group != null ? group : "");
            }
            sqLiteDatabase.insert(TABLE_NAME, null, contentValues);
        } catch (Exception e) {
            XLog.e("DATABASE: insert error");
        }
    }

    // 修改历史记录名称
    public static void updateHistoryLocation(SQLiteDatabase sqLiteDatabase, String locID, String location) {
        try {
            ContentValues contentValues = new ContentValues();
            contentValues.put(DB_COLUMN_LOCATION, location);
            sqLiteDatabase.update(TABLE_NAME, contentValues, DB_COLUMN_ID + " = ?", new String[]{locID});
        } catch (Exception e) {
            XLog.e("DATABASE: update error");
        }
    }

    public static void setFavorite(SQLiteDatabase db, String locID, boolean favorite) {
        try {
            ContentValues cv = new ContentValues();
            cv.put(DB_COLUMN_FAVORITE, favorite ? 1 : 0);
            db.update(TABLE_NAME, cv, DB_COLUMN_ID + " = ?", new String[]{locID});
        } catch (Exception e) {
            XLog.e("DATABASE: setFavorite error");
        }
    }

    public static void setPinned(SQLiteDatabase db, String locID, boolean pinned) {
        try {
            ContentValues cv = new ContentValues();
            cv.put(DB_COLUMN_PINNED, pinned ? 1 : 0);
            db.update(TABLE_NAME, cv, DB_COLUMN_ID + " = ?", new String[]{locID});
        } catch (Exception e) {
            XLog.e("DATABASE: setPinned error");
        }
    }

    public static void setGroup(SQLiteDatabase db, String locID, String group) {
        try {
            ContentValues cv = new ContentValues();
            cv.put(DB_COLUMN_GROUP, group != null ? group.trim() : "");
            db.update(TABLE_NAME, cv, DB_COLUMN_ID + " = ?", new String[]{locID});
        } catch (Exception e) {
            XLog.e("DATABASE: setGroup error");
        }
    }

    public static List<String> queryGroups(SQLiteDatabase db) {
        List<String> groups = new ArrayList<>();
        try (Cursor c = db.rawQuery(
                "SELECT DISTINCT " + DB_COLUMN_GROUP + " FROM " + TABLE_NAME +
                        " WHERE " + DB_COLUMN_GROUP + " != '' ORDER BY " + DB_COLUMN_GROUP,
                null
        )) {
            while (c.moveToNext()) {
                groups.add(c.getString(0));
            }
        } catch (Exception e) {
            XLog.e("DATABASE: queryGroups error");
        }
        return groups;
    }
}
