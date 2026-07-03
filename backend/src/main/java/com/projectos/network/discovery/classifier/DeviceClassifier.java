package com.projectos.network.discovery.classifier;

import java.util.List;

import com.projectos.network.discovery.model.DeviceIdentityHint;
import com.projectos.network.discovery.model.DeviceObservation;

public interface DeviceClassifier {
    List<DeviceIdentityHint> classify(List<DeviceObservation> observations);
}
