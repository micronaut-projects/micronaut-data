import { OracleTransactional } from "java:io.micronaut.transaction.annotation";
import { Singleton } from "java:jakarta.inject";
import type { long } from "micronaut";
import { Seat } from "./Seat";
import { SeatRepository } from "./SeatRepository";

@Singleton
export class BookingService {
    constructor(private readonly seatRepository: SeatRepository) {
    }

    @OracleTransactional({ sessionless: OracleTransactional.Sessionless.SUSPEND, timeout: 60 })
    async holdSeat(seat: Seat): Promise<long> {
        return (await this.seatRepository.save(seat)).id!;
    }

    @OracleTransactional({ sessionless: OracleTransactional.Sessionless.RESUME_AND_SUSPEND })
    async confirmPayment(id: long): Promise<void> {
        await this.changeStatus(id, "PAID");
    }

    @OracleTransactional({ sessionless: OracleTransactional.Sessionless.REQUIRES_SUSPENDED })
    async ticketSeat(id: long): Promise<void> {
        await this.changeStatus(id, "TICKETED");
    }

    private async changeStatus(id: long, status: string): Promise<void> {
        const seat = (await this.seatRepository.findById(id)).orElse(null);
        if (seat === null) {
            throw new Error("Seat not found");
        }
        seat.status = status;
        await this.seatRepository.update(seat);
    }
}
