import { MultiPoint, Point } from "java:io.micronaut.data.model.geo";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import type { JavaOptional } from "micronaut";
import { GeographyEntityJson } from "./GeographyEntityJson";
import { GeographyEntityJsonRepository } from "./GeographyEntityJsonRepository";
import { GeographyEntityWkt } from "./GeographyEntityWkt";
import { GeographyEntityWktRepository } from "./GeographyEntityWktRepository";

@MicronautTest({ transactional: false })
export class GeographyRepositorySpec {
    @Inject jsonRepository!: GeographyEntityJsonRepository;
    @Inject wktRepository!: GeographyEntityWktRepository;

    @Test
    async testCrudWhenJsonConversionUsed(): Promise<void> {
        const repository = this.jsonRepository;
        const saved = await repository.save(new GeographyEntityJson(new Point(10, 11), points(21, 22, 23, 24)));
        this.assertStored(await repository.findById(saved.id!), new Point(10, 11), points(21, 22, 23, 24));

        saved.point = new Point(31, 32);
        saved.multiPoint = points(41, 42, 43, 44);
        await repository.update(saved);
        this.assertStored(await repository.findById(saved.id!), new Point(31, 32), points(41, 42, 43, 44));

        saved.multiPoint = null;
        await repository.update(saved);
        const updated = (await repository.findById(saved.id!)).orElseThrow();
        Assertions.assertEquals(new Point(31, 32), updated.point);
        Assertions.assertNull(updated.multiPoint);
    }

    @Test
    async testCrudWhenWktConversionUsed(): Promise<void> {
        const repository = this.wktRepository;
        const saved = await repository.save(new GeographyEntityWkt(new Point(10, 11), points(21, 22, 23, 24)));
        this.assertStored(await repository.findById(saved.id!), new Point(10, 11), points(21, 22, 23, 24));

        saved.point = new Point(31, 32);
        saved.multiPoint = points(41, 42, 43, 44);
        await repository.update(saved);
        this.assertStored(await repository.findById(saved.id!), new Point(31, 32), points(41, 42, 43, 44));

        saved.multiPoint = null;
        await repository.update(saved);
        const updated = (await repository.findById(saved.id!)).orElseThrow();
        Assertions.assertEquals(new Point(31, 32), updated.point);
        Assertions.assertNull(updated.multiPoint);
    }

    private assertStored(found: JavaOptional<GeographyEntityJson | GeographyEntityWkt>,
                         point: Point, multiPoint: MultiPoint): void {
        const entity = found.orElseThrow();
        Assertions.assertEquals(point, entity.point);
        Assertions.assertEquals(multiPoint, entity.multiPoint);
    }
}

function points(x1: number, y1: number, x2: number, y2: number): MultiPoint {
    return new MultiPoint([new Point(x1, y1), new Point(x2, y2)]);
}
