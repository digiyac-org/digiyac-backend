package com.digiyac.core.campus.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.campus.dto.CampusBoundaryRequest;
import com.digiyac.core.campus.dto.UniversityRequest;
import com.digiyac.core.campus.dto.UniversityResponse;
import com.digiyac.core.campus.dto.UniversityStatusRequest;
import com.digiyac.core.campus.entity.UniversityEntity;
import com.digiyac.core.campus.repository.UniversityRepository;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class CampusService {

    private static final GeometryFactory GEOMETRY_FACTORY =
            new GeometryFactory(new PrecisionModel(), 4326);

    private final UniversityRepository universityRepository;

    public CampusService(UniversityRepository universityRepository) {
        this.universityRepository = universityRepository;
    }

    @Transactional
    public UniversityResponse create(UniversityRequest request) {
        String slug = request.slug().trim().toLowerCase(Locale.ROOT);
        if (universityRepository.existsBySlug(slug)) {
            throw DomainException.conflict("University slug already exists");
        }
        UniversityEntity entity = new UniversityEntity(
                request.name(),
                slug,
                request.currency(),
                request.baseFeeMinor(),
                request.commissionBps(),
                request.debtLimitMinor(),
                request.surgeMultiplier()
        );
        return UniversityResponse.from(universityRepository.save(entity));
    }

    public List<UniversityResponse> list() {
        return universityRepository.findAll().stream()
                .map(UniversityResponse::from)
                .toList();
    }

    public UniversityResponse get(UUID universityId) {
        return UniversityResponse.from(requireUniversity(universityId));
    }

    @Transactional
    public UniversityResponse update(UUID universityId, UniversityRequest request) {
        UniversityEntity university = requireUniversity(universityId);
        String slug = request.slug().trim().toLowerCase(Locale.ROOT);
        if (!university.getSlug().equals(slug)
                && universityRepository.existsBySlug(slug)) {
            throw DomainException.conflict("University slug already exists");
        }
        university.update(
                request.name(),
                slug,
                request.currency(),
                request.baseFeeMinor(),
                request.commissionBps(),
                request.debtLimitMinor(),
                request.surgeMultiplier()
        );
        return UniversityResponse.from(universityRepository.save(university));
    }

    @Transactional
    public UniversityResponse setStatus(UUID universityId, UniversityStatusRequest request) {
        UniversityEntity university = requireUniversity(universityId);
        university.setActive(request.active());
        return UniversityResponse.from(universityRepository.save(university));
    }

    @Transactional
    public UniversityResponse setBoundary(UUID universityId, CampusBoundaryRequest request) {
        UniversityEntity university = requireUniversity(universityId);
        Coordinate[] coordinates = new Coordinate[request.points().size()];
        for (int i = 0; i < request.points().size(); i++) {
            var point = request.points().get(i);
            coordinates[i] = new Coordinate(
                    point.lng().doubleValue(),
                    point.lat().doubleValue()
            );
        }
        Coordinate first = coordinates[0];
        if (!first.equals2D(coordinates[coordinates.length - 1])) {
            Coordinate[] closed = new Coordinate[coordinates.length + 1];
            System.arraycopy(coordinates, 0, closed, 0, coordinates.length);
            closed[closed.length - 1] = new Coordinate(first.x, first.y);
            coordinates = closed;
        }
        if (coordinates.length < 4) {
            throw new IllegalArgumentException("Campus boundary requires at least 3 unique points");
        }
        Polygon polygon = GEOMETRY_FACTORY.createPolygon(coordinates);
        polygon.setSRID(4326);
        if (!polygon.isValid()) {
            throw new IllegalArgumentException("Campus boundary polygon is invalid");
        }
        university.setCampusBoundary(polygon);
        return UniversityResponse.from(universityRepository.save(university));
    }

    public UniversityEntity requireUniversity(UUID universityId) {
        return universityRepository.findById(universityId)
                .orElseThrow(() -> DomainException.notFound("University not found"));
    }
}
