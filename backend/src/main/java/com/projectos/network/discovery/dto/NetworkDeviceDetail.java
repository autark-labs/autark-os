package com.projectos.network.discovery.dto;

import java.util.List;

import com.projectos.network.discovery.model.DeviceIdentityHint;
import com.projectos.network.discovery.model.DeviceObservation;
import com.projectos.network.discovery.model.NetworkDevice;

public record NetworkDeviceDetail(
        NetworkDevice device,
        List<DeviceIdentityHint> identityHints,
        List<DeviceObservation> observations) {
}
