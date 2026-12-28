package com.zcshou.database;

import java.util.ArrayList;
import java.util.List;

public class RouteModel {
    public long id;
    public String name;
    public List<RoutePoint> points = new ArrayList<>();
    public double totalDistance;
    public boolean favorite;
    public boolean pinned;
    public String groupName;
    public long timestamp;
}
