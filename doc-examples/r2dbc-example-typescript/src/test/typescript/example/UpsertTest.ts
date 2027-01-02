import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { Flight } from "./Flight";
import { FlightRepository } from "./FlightRepository";

@MicronautTest({ transactional: false })
export class UpsertTest {
    @Inject flightRepository!: FlightRepository;

    @BeforeEach
    async cleanUp(): Promise<void> {
        await this.flightRepository.deleteAll();
    }

    @Test
    async testUpsertMono(): Promise<void> {
        await this.flightRepository.upsertMono(new Flight("MN100", "Athens", "London"));
        await this.assertFlight("MN100", "Athens", "London");

        await this.flightRepository.upsertMono(new Flight("MN100", "Athens", "Paris"));
        await this.assertFlight("MN100", "Athens", "Paris");
        Assertions.assertEquals(1, await this.flightRepository.count());
    }

    @Test
    async testUpsertFlux(): Promise<void> {
        await this.upsert(new Flight("MN101", "Athens", "London"), new Flight("MN102", "Athens", "Paris"));
        await this.assertFlight("MN101", "Athens", "London");
        await this.assertFlight("MN102", "Athens", "Paris");

        await this.upsert(new Flight("MN101", "Athens", "Rome"), new Flight("MN102", "Athens", "Madrid"));
        await this.assertFlight("MN101", "Athens", "Rome");
        await this.assertFlight("MN102", "Athens", "Madrid");
        Assertions.assertEquals(2, await this.flightRepository.count());
    }

    private async upsert(...flights: Flight[]): Promise<void> {
        let count = 0;
        for await (const _ of this.flightRepository.upsertFlux(flights)) {
            count++;
        }
        Assertions.assertEquals(flights.length, count);
    }

    private async assertFlight(number: string, origin: string, destination: string): Promise<void> {
        const flight = (await this.flightRepository.findById(number)).orElseThrow();
        Assertions.assertEquals(origin, flight.origin);
        Assertions.assertEquals(destination, flight.destination);
    }
}
