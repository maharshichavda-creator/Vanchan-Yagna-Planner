package com.psm.yagna.service;

import com.psm.yagna.config.YagnaProperties;
import com.psm.yagna.domain.AllocationLock;
import com.psm.yagna.domain.BookingStatus;
import com.psm.yagna.domain.Haribhakt;
import com.psm.yagna.domain.VanchanBook;
import com.psm.yagna.domain.VanchanBooking;
import com.psm.yagna.dto.VanchanBookingDto;
import com.psm.yagna.dto.VanchanSummaryDto;
import com.psm.yagna.exception.ConflictException;
import com.psm.yagna.exception.ResourceNotFoundException;
import com.psm.yagna.repository.AllocationLockRepository;
import com.psm.yagna.repository.VanchanBookRepository;
import com.psm.yagna.repository.VanchanBookingRepository;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VanchanService {

    /** The first page that has not been handed out yet in the current round. */
    private record NextPage(VanchanBook book, int page, int round) {
    }

    private final VanchanBookingRepository bookingRepository;
    private final VanchanBookRepository bookRepository;
    private final AllocationLockRepository lockRepository;
    private final HaribhaktService haribhaktService;
    private final int pagesPerBooking;

    public VanchanService(VanchanBookingRepository bookingRepository, VanchanBookRepository bookRepository,
                          AllocationLockRepository lockRepository, HaribhaktService haribhaktService,
                          YagnaProperties properties) {
        this.bookingRepository = bookingRepository;
        this.bookRepository = bookRepository;
        this.lockRepository = lockRepository;
        this.haribhaktService = haribhaktService;
        this.pagesPerBooking = properties.vanchan().pagesPerBooking();
    }

    @Transactional(readOnly = true)
    public VanchanSummaryDto summary() {
        List<VanchanBook> books = bookRepository.findAllByOrderBySequenceNoAsc();
        int totalPages = books.stream().mapToInt(VanchanBook::getTotalPages).sum();
        Optional<NextPage> next = nextPage();
        int allocated = next
                .map(n -> books.stream()
                        .filter(b -> b.getSequenceNo() < n.book().getSequenceNo())
                        .mapToInt(VanchanBook::getTotalPages).sum() + n.page() - 1)
                .orElse(0);
        return new VanchanSummaryDto(pagesPerBooking, books.size(), totalPages, allocated, totalPages - allocated,
                next.map(n -> n.book().getTitle()).orElse(null), next.map(NextPage::page).orElse(null));
    }

    @Transactional(readOnly = true)
    public List<VanchanBookingDto> list(Long haribhaktId) {
        return bookingRepository.findByHaribhaktIdOrderByIdDesc(haribhaktId).stream()
                .map(b -> VanchanBookingDto.from(b, pushpNumber(b)))
                .toList();
    }

    @Transactional
    public VanchanBookingDto book(Long haribhaktId) {
        Haribhakt haribhakt = haribhaktService.getOrThrow(haribhaktId);
        if (bookingRepository.existsByHaribhaktIdAndStatus(haribhaktId, BookingStatus.BOOKED)) {
            throw new ConflictException("Please mark your previous vanchan slot as completed before booking a new one");
        }

        // Serialize allocation so two haribhakts can never be handed the same page range.
        lockRepository.lockByName(AllocationLock.VANCHAN)
                .orElseThrow(() -> new IllegalStateException("Vanchan allocation lock missing"));
        NextPage next = nextPage()
                .orElseThrow(() -> new ConflictException("No vanchan books are available yet"));
        // A booking never spans two books: the last booking of a book may be shorter than the usual size.
        int end = Math.min(next.page() + pagesPerBooking - 1, next.book().getTotalPages());
        VanchanBooking saved = bookingRepository.save(
                new VanchanBooking(haribhakt, next.book(), next.round(), LocalDate.now(), next.page(), end));
        return VanchanBookingDto.from(saved, pushpNumber(saved));
    }

    /** "Vanchan pushp" number: the booking's position in the sequence of all bookings of all haribhakts. */
    private long pushpNumber(VanchanBooking booking) {
        return bookingRepository.countByIdLessThanEqual(booking.getId());
    }

    /** After the last page of the last book, allocation starts again at page 1 of the first book (next round). */
    private Optional<NextPage> nextPage() {
        Optional<VanchanBook> firstBook = bookRepository.findAllByOrderBySequenceNoAsc().stream().findFirst();
        Optional<VanchanBooking> last = bookingRepository.findFirstByOrderByRoundNoDescBookSequenceNoDescEndPageDesc();
        if (last.isEmpty()) {
            return firstBook.map(b -> new NextPage(b, 1, 1));
        }
        int round = last.get().getRoundNo();
        VanchanBook book = last.get().getBook();
        if (last.get().getEndPage() < book.getTotalPages()) {
            return Optional.of(new NextPage(book, last.get().getEndPage() + 1, round));
        }
        Optional<NextPage> nextBook = bookRepository.findFirstBySequenceNoGreaterThanOrderBySequenceNoAsc(book.getSequenceNo())
                .map(b -> new NextPage(b, 1, round));
        return nextBook.isPresent() ? nextBook : firstBook.map(b -> new NextPage(b, 1, round + 1));
    }

    @Transactional
    public VanchanBookingDto complete(Long bookingId, Long haribhaktId) {
        VanchanBooking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        if (!booking.getHaribhakt().getId().equals(haribhaktId)) {
            throw new ResourceNotFoundException("Booking not found");
        }
        booking.markCompleted();
        return VanchanBookingDto.from(booking, pushpNumber(booking));
    }
}
