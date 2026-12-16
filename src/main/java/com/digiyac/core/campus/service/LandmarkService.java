package com.digiyac.core.campus.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.campus.dto.LandmarkRequest;
import com.digiyac.core.campus.dto.LandmarkResponse;
import com.digiyac.core.campus.dto.LandmarkStatusRequest;
import com.digiyac.core.campus.entity.CampusLandmarkEntity;
import com.digiyac.core.campus.repository.CampusLandmarkRepository;
import com.digiyac.core.campus.repository.UniversityRepository;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class LandmarkService {

    private static final GeometryFactory GEOMETRY_FACTORY =
            new GeometryFactory(new PrecisionModel(), 4326);

    private final CampusLandmarkRepository landmarkRepository;
    private final UniversityRepository universityRepository;

    public LandmarkService(
            CampusLandmarkRepository landmarkRepository,
            UniversityRepository universityRepository
    ) {
        this.landmarkRepository = landmarkRepository;
        this.universityRepository = universityRepository;
    }

    @Transactional
    public LandmarkResponse create(UUID universityId, LandmarkRequest request) {
        requireUniversity(universityId);
        Point point = createPoint(request.lat().doubleValue(), request.lng().doubleValue());
        CampusLandmarkEntity landmark = new CampusLandmarkEntity(
                universityId,
                request.name(),
                request.zoneCode(),
                point
        );
        return LandmarkResponse.from(landmarkRepository.save(landmark));
    }

    public List<LandmarkResponse> list(UUID universityId) {
        requireUniversity(universityId);
        return landmarkRepository.findByUniversityIdOrderByNameAsc(universityId).stream()
                .map(LandmarkResponse::from)
                .toList();
    }

    public LandmarkResponse get(UUID landmarkId) {
        return LandmarkResponse.from(requireLandmark(landmarkId));
    }

    @Transactional
    public LandmarkResponse update(UUID landmarkId, LandmarkRequest request) {
        CampusLandmarkEntity landmark = requireLandmark(landmarkId);
        Point point = createPoint(request.lat().doubleValue(), request.lng().doubleValue());
        landmark.update(request.name(), request.zoneCode(), point);
        return LandmarkResponse.from(landmarkRepository.save(landmark));
    }

    @Transactional
    public LandmarkResponse setStatus(UUID landmarkId, LandmarkStatusRequest request) {
        CampusLandmarkEntity landmark = requireLandmark(landmarkId);
        landmark.setActive(request.active());
        return LandmarkResponse.from(landmarkRepository.save(landmark));
    }

    private void requireUniversity(UUID universityId) {
        if (!universityRepository.existsById(universityId)) {
            throw DomainException.notFound("University not found");
        }
    }

    private CampusLandmarkEntity requireLandmark(UUID landmarkId) {
        return landmarkRepository.findById(landmarkId)
                .orElseThrow(() -> DomainException.notFound("Landmark not found"));
    }

    private static Point createPoint(double lat, double lng) {
        Point point = GEOMETRY_FACTORY.createPoint(new Coordinate(lng, lat));
        point.setSRID(4326);
        return point;
    }
}
