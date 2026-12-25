import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { OracleSessionlessTransactionPropagationOperations } from "java:io.micronaut.transaction.jdbc.oracle";
import { Inject } from "java:jakarta.inject";
import { Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { BookingService } from "./BookingService";
import { Seat } from "./Seat";
import { SeatRepository } from "./SeatRepository";

@MicronautTest({ transactional: false })
export class BookingServiceTest {
    @Inject bookingService!: BookingService;
    @Inject seatRepository!: SeatRepository;
    @Inject propagationOperations!: OracleSessionlessTransactionPropagationOperations;

    @BeforeEach
    async cleanUp(): Promise<void> {
        await this.seatRepository.deleteAll();
    }

    @Test
    async testTransactionResumed(): Promise<void> {
        const { bookingService, seatRepository, propagationOperations } = this;
        await propagationOperations.withPropagation(async () => {
            const seatId = await bookingService.holdSeat(new Seat("JU501", "2c", "msid"));
            Assertions.assertEquals(0, await seatRepository.count());
            await bookingService.ticketSeat(seatId);
        });
        await this.assertTicketedSeat();
    }

    @Test
    async testCurrentTransactionIdExportsSuspendedTransactionId(): Promise<void> {
        const { bookingService, seatRepository, propagationOperations } = this;
        // tag::propagation[]
        const { seatId, transactionId } = await propagationOperations.withPropagation(async () => {
            const seatId = await bookingService.holdSeat(new Seat("JU502", "3a", "msid"));
            return { seatId, transactionId: propagationOperations.currentTransactionId().orElseThrow() };
        });
        await propagationOperations.withPropagation(transactionId, async () => {
            await bookingService.confirmPayment(seatId);
            Assertions.assertEquals(transactionId, propagationOperations.currentTransactionId().orElseThrow());
        });
        Assertions.assertEquals(0, await seatRepository.count());
        await propagationOperations.withPropagation(transactionId, async () => {
            await bookingService.ticketSeat(seatId);
        });
        // end::propagation[]
        await this.assertTicketedSeat();
    }

    private async assertTicketedSeat(): Promise<void> {
        const seats = [...await this.seatRepository.findAll()];
        Assertions.assertEquals("TICKETED", seats.map(seat => seat.status).join());
    }
}
