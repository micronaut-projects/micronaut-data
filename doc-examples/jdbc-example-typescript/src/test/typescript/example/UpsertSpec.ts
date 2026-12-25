import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import type { long } from "micronaut";
import { Flight } from "./Flight";
import { FlightRepository } from "./FlightRepository";
import { Passenger } from "./Passenger";
import { PassengerRepository } from "./PassengerRepository";

@MicronautTest
export class UpsertSpec {
    @Inject flightRepository!: FlightRepository;

    @Inject passengerRepository!: PassengerRepository;

    @BeforeEach
    async cleanUp(): Promise<void> {
        await this.flightRepository.deleteAll();
        await this.passengerRepository.deleteAll();
    }

    @Test
    async testUpsert(): Promise<void> {
        const flight = new Flight("MN100", "Athens", "London");
        await this.flightRepository.upsert(flight);
        await this.assertFlight("MN100", "Athens", "London");

        flight.destination = "Paris";
        await this.flightRepository.upsert(flight);
        await this.assertFlight("MN100", "Athens", "Paris");
        Assertions.assertEquals(1, await this.flightRepository.count());
    }

    @Test
    async testUpsertAll(): Promise<void> {
        const flight1 = new Flight("MN101", "Athens", "London");
        const flight2 = new Flight("MN102", "Athens", "Paris");
        await this.flightRepository.upsertAll([flight1, flight2]);
        flight1.destination = "Rome";
        flight2.destination = "Madrid";
        await this.flightRepository.upsertAll([flight1, flight2]);
        await this.assertFlight("MN101", "Athens", "Rome");
        await this.assertFlight("MN102", "Athens", "Madrid");
        Assertions.assertEquals(2, await this.flightRepository.count());
    }

    @Test
    async testPut(): Promise<void> {
        const flight = new Flight("MN103", "Athens", "London");
        await this.flightRepository.put(flight);
        flight.destination = "Paris";
        await this.flightRepository.put(flight);
        await this.assertFlight("MN103", "Athens", "Paris");
        Assertions.assertEquals(1, await this.flightRepository.count());
    }

    @Test
    async testPutAll(): Promise<void> {
        const flight1 = new Flight("MN104", "Belgrade", "London");
        const flight2 = new Flight("MN105", "Belgrade", "Paris");
        await this.flightRepository.putAll([flight1, flight2]);
        flight1.destination = "Rome";
        flight2.destination = "Madrid";
        await this.flightRepository.putAll([flight1, flight2]);
        await this.assertFlight("MN104", "Belgrade", "Rome");
        await this.assertFlight("MN105", "Belgrade", "Madrid");
        Assertions.assertEquals(2, await this.flightRepository.count());
    }

    @Test
    async testUpsertByEmail(): Promise<void> {
        const passenger = await this.passengerRepository.upsertByEmail(new Passenger("test@example.com", "testFN", "testLN"));
        Assertions.assertNotNull(passenger.id);
        await this.assertPassenger(passenger.id!, "test@example.com", "testFN", "testLN");

        // no id: only the email tells that the passenger exists
        await this.passengerRepository.upsertByEmail(new Passenger("test@example.com", "testFN2", "testLN"));
        await this.assertPassenger(passenger.id!, "test@example.com", "testFN2", "testLN");
        Assertions.assertEquals(1, await this.passengerRepository.count());
    }

    @Test
    async testUpsertAllByEmail(): Promise<void> {
        const [passenger1, passenger2] = await this.passengerRepository.upsertAllByEmail([
            new Passenger("test1@example.com", "testFN1", "testLN1"),
            new Passenger("test2@example.com", "testFN2", "testLN2")
        ]);
        Assertions.assertNotNull(passenger1.id);
        Assertions.assertNotNull(passenger2.id);

        await this.passengerRepository.upsertAllByEmail([
            new Passenger("test1@example.com", "testFN3", "testLN1"),
            new Passenger("test2@example.com", "testFN2", "testLN4")
        ]);
        await this.assertPassenger(passenger1.id!, "test1@example.com", "testFN3", "testLN1");
        await this.assertPassenger(passenger2.id!, "test2@example.com", "testFN2", "testLN4");
        Assertions.assertEquals(2, await this.passengerRepository.count());
    }

    private async assertFlight(number: string, origin: string, destination: string): Promise<void> {
        const flight = (await this.flightRepository.findById(number)).orElseThrow();
        Assertions.assertEquals(origin, flight.origin);
        Assertions.assertEquals(destination, flight.destination);
    }

    private async assertPassenger(id: long, email: string, firstName: string, lastName: string): Promise<void> {
        const passenger = (await this.passengerRepository.findById(id)).orElseThrow();
        Assertions.assertEquals(email, passenger.email);
        Assertions.assertEquals(firstName, passenger.firstName);
        Assertions.assertEquals(lastName, passenger.lastName);
    }
}
