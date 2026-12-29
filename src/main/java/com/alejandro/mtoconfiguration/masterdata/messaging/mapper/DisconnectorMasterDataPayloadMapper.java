package com.alejandro.mtoconfiguration.masterdata.messaging.mapper;

import com.alejandro.mtoconfiguration.entity.commons.LiveReferences;
import com.alejandro.mtoconfiguration.entity.infrastructure.Disconnector;
import com.alejandro.mtoconfiguration.entity.infrastructure.Profile;
import com.alejandro.mtoconfiguration.entity.infrastructure.Station;
import com.alejandro.mtoconfiguration.entity.infrastructure.Track;
import com.alejandro.mtoconfiguration.entity.lov.DisconnectorFunction;
import com.alejandro.mtoconfiguration.masterdata.messaging.MasterDataEntityPayloadMapper;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class DisconnectorMasterDataPayloadMapper implements MasterDataEntityPayloadMapper<Disconnector> {

    @Override
    public Class<Disconnector> supportedType() {
        return Disconnector.class;
    }

    @Override
    public Map<String, Object> toPayload(Disconnector disconnector) {
        Map<String, Object> values = new LinkedHashMap<>();

        values.put("id", disconnector.getId());
        values.put("name", disconnector.getName());
        values.put("onLoad", disconnector.getOnLoad());
        values.put("normallyOpen", disconnector.getNormallyOpen());
        values.put("driveType", disconnector.getDriveType() == null
                ? null
                : disconnector.getDriveType().name());
        values.put("station", toStationPayload(LiveReferences.orNull(disconnector.getStation())));
        // null en un seccionador que no esta en un poste: el poste es opcional (V25).
        values.put("profile", toProfilePayload(LiveReferences.orNull(disconnector.getProfile())));
        // El KP, solo de un seccionador sin poste (V26); en uno en un poste, null: es el de su perfil.
        values.put("kp", disconnector.getKp());
        // La via: sin poste, la suya (V26); con poste, la que maniobra cuando no es la del poste (en
        // un haz de vias cuelga a veces del poste de una y aisla otra), y si no, null: la de su perfil.
        values.put("track", toTrackPayload(LiveReferences.orNull(disconnector.getTrack())));
        // La otra via de uno que pone dos en paralelo (V27), con poste o sin el; null en los demas.
        values.put("connectedTrack", toTrackPayload(LiveReferences.orNull(disconnector.getConnectedTrack())));
        values.put("disconnectorFunction", toDisconnectorFunctionPayload(disconnector.getDisconnectorFunction()));

        return values;
    }

    private Map<String, Object> toStationPayload(Station station) {
        if (station == null) {
            return null;
        }

        Map<String, Object> values = new LinkedHashMap<>();
        values.put("id", station.getId());
        values.put("name", station.getName());
        // Un seccionador sin poste ni via solo se sabe de que paquete es por su estacion. El id sale
        // del proxy, sin cargar el paquete.
        values.put("executionPackageId", station.getExecutionPackage() == null
                ? null
                : station.getExecutionPackage().getId());
        return values;
    }

    private Map<String, Object> toProfilePayload(Profile profile) {
        if (profile == null) {
            return null;
        }

        Map<String, Object> values = new LinkedHashMap<>();
        values.put("id", profile.getId());
        values.put("profileId", profile.getProfileId());
        values.put("kp", profile.getKp());
        return values;
    }

    private Map<String, Object> toTrackPayload(Track track) {
        if (track == null) {
            return null;
        }

        Map<String, Object> values = new LinkedHashMap<>();
        values.put("id", track.getId());
        values.put("name", track.getName());
        return values;
    }

    private Map<String, Object> toDisconnectorFunctionPayload(DisconnectorFunction disconnectorFunction) {
        if (disconnectorFunction == null) {
            return null;
        }

        Map<String, Object> values = new LinkedHashMap<>();
        values.put("id", disconnectorFunction.getId());
        values.put("code", disconnectorFunction.getCode());
        return values;
    }

}
