package com.chery.canmanager.interfaces;

oneway interface ICanFuncLister {
    void onFuncChange(int signalId, int area, String value);
    void onFuncChangeArray(int signalId, int area, in List value);
    void onFuncChangeIds(in List signalIds, int area, in List values);
    void onFuncChangeInt(int signalId, int area, int value);
    void onFuncChangeBoolean(int signalId, int area, boolean value);
    void onFuncChangeFloat(int signalId, int area, float value);
}
