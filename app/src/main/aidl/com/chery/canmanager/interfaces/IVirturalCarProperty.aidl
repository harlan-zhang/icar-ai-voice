package com.chery.canmanager.interfaces;

import com.chery.canmanager.interfaces.ICanFuncLister;
import com.chery.canmanager.interfaces.IConnectStateCallback;

interface IVirturalCarProperty {
    void register(int signalId, ICanFuncLister listener);
    void registerList(in List signalIds, ICanFuncLister listener);
    void unRegister(int signalId, ICanFuncLister listener);
    void unRegisterList(in List signalIds, ICanFuncLister listener);
    void sendData(int signalId, int area, int value);
    void sendDataArray(int signalId, int area, in List value);
    int getData(int signalId, int area);
    List getDataArray(int signalId, int area);
    void sendDataFloat(int signalId, int area, float value);
    void sendDataString(int signalId, int area, String value);
    void sendDataBoolean(int signalId, int area, boolean value);
    void sendDataIds(in List signalIds, int area, in List values);
    float getDataFloat(int signalId, int area);
    String getDataString(int signalId, int area);
    boolean getDataBoolean(int signalId, int area);
    void registerConnectCallback(IConnectStateCallback callback);
    void unRegisterConnectCallback(IConnectStateCallback callback);
}
