package com.zcshou.database;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.elvishew.xlog.XLog;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

public class DataBaseRoute extends SQLiteOpenHelper {
    public static final String TABLE_NAME = "Routes";
    public static final String COL_ID = "id";
    public static final String COL_NAME = "name";
    public static final String COL_POINTS_JSON = "points_json";
    public static final String COL_DISTANCE = "distance_meters";
    public static final String COL_FAVORITE = "favorite";
    public static final String COL_PINNED = "pinned";
    public static final String COL_GROUP = "group_name";
    public static final String COL_TIMESTAMP = "timestamp";

    private static final int DB_VERSION = 1;
    private static final String DB_NAME = "Routes.db";

    private static final String CREATE_TABLE = "CREATE TABLE IF NOT EXISTS " + TABLE_NAME + " (" +
            COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, " +
            COL_NAME + " TEXT NOT NULL, " +
            COL_POINTS_JSON + " TEXT NOT NULL, " +
            COL_DISTANCE + " REAL NOT NULL DEFAULT 0, " +
            COL_FAVORITE + " INTEGER NOT NULL DEFAULT 0, " +
            COL_PINNED + " INTEGER NOT NULL DEFAULT 0, " +
            COL_GROUP + " TEXT NOT NULL DEFAULT '', " +
            COL_TIMESTAMP + " BIGINT NOT NULL)";

    public DataBaseRoute(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL(CREATE_TABLE);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Non-destructive future migrations go here
    }

    public static String serializePoints(List<RoutePoint> points) {
        JSONArray arr = new JSONArray();
        if (points != null) {
            for (RoutePoint p : points) {
                try {
                    arr.put(p.toJson());
                } catch (JSONException e) {
                    XLog.e("DataBaseRoute: serializePoints error");
                }
            }
        }
        return arr.toString();
    }

    public static List<RoutePoint> deserializePoints(String json) {
        List<RoutePoint> result = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return result;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                result.add(RoutePoint.fromJson(arr.getJSONObject(i)));
            }
        } catch (JSONException e) {
            XLog.e("DataBaseRoute: deserializePoints error");
        }
        return result;
    }

    public long insertRoute(String name, List<RoutePoint> points, double totalDistance, String groupName) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_NAME, name);
        cv.put(COL_POINTS_JSON, serializePoints(points));
        cv.put(COL_DISTANCE, totalDistance);
        cv.put(COL_FAVORITE, 0);
        cv.put(COL_PINNED, 0);
        cv.put(COL_GROUP, groupName != null ? groupName : "");
        cv.put(COL_TIMESTAMP, System.currentTimeMillis() / 1000L);
        return db.insert(TABLE_NAME, null, cv);
    }

    public List<RouteModel> queryRoutes(boolean onlyFavorite, String groupFilter) {
        List<RouteModel> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        StringBuilder selection = new StringBuilder("1=1");
        List<String> args = new ArrayList<>();
        if (onlyFavorite) {
            selection.append(" AND ").append(COL_FAVORITE).append(" = 1");
        }
        if (groupFilter != null && !groupFilter.isEmpty()) {
            selection.append(" AND ").append(COL_GROUP).append(" = ?");
            args.add(groupFilter);
        }
        try (Cursor cursor = db.query(
                TABLE_NAME,
                null,
                selection.toString(),
                args.toArray(new String[0]),
                null,
                null,
                COL_PINNED + " DESC, " + COL_TIMESTAMP + " DESC"
        )) {
            while (cursor.moveToNext()) {
                RouteModel m = new RouteModel();
                m.id = cursor.getLong(cursor.getColumnIndexOrThrow(COL_ID));
                m.name = cursor.getString(cursor.getColumnIndexOrThrow(COL_NAME));
                m.points = deserializePoints(cursor.getString(cursor.getColumnIndexOrThrow(COL_POINTS_JSON)));
                m.totalDistance = cursor.getDouble(cursor.getColumnIndexOrThrow(COL_DISTANCE));
                m.favorite = cursor.getInt(cursor.getColumnIndexOrThrow(COL_FAVORITE)) == 1;
                m.pinned = cursor.getInt(cursor.getColumnIndexOrThrow(COL_PINNED)) == 1;
                m.groupName = cursor.getString(cursor.getColumnIndexOrThrow(COL_GROUP));
                m.timestamp = cursor.getLong(cursor.getColumnIndexOrThrow(COL_TIMESTAMP));
                list.add(m);
            }
        }
        return list;
    }

    public void updateRouteMeta(long id, String name, boolean favorite, boolean pinned, String groupName) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        if (name != null) cv.put(COL_NAME, name);
        cv.put(COL_FAVORITE, favorite ? 1 : 0);
        cv.put(COL_PINNED, pinned ? 1 : 0);
        cv.put(COL_GROUP, groupName != null ? groupName : "");
        db.update(TABLE_NAME, cv, COL_ID + " = ?", new String[]{String.valueOf(id)});
    }

    public void deleteRoute(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete(TABLE_NAME, COL_ID + " = ?", new String[]{String.valueOf(id)});
    }

    public List<String> queryGroups() {
        List<String> groups = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.rawQuery(
                "SELECT DISTINCT " + COL_GROUP + " FROM " + TABLE_NAME + " WHERE " + COL_GROUP + " != '' ORDER BY " + COL_GROUP,
                null
        )) {
            while (cursor.moveToNext()) {
                groups.add(cursor.getString(0));
            }
        }
        return groups;
    }
}
