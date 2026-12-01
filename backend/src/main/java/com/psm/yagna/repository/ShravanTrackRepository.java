package com.psm.yagna.repository;

import com.psm.yagna.domain.ShravanTrack;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ShravanTrackRepository extends JpaRepository<ShravanTrack, Long> {

    @Query("""
            select t from ShravanTrack t
            where not exists (select 1 from ShravanBooking b where b.track = t and b.roundNo = :roundNo)
            order by t.sequenceNo
            """)
    List<ShravanTrack> findUnallocated(int roundNo, Pageable pageable);

    @Query("select count(t) from ShravanTrack t where not exists (select 1 from ShravanBooking b where b.track = t and b.roundNo = :roundNo)")
    long countUnallocated(int roundNo);

    @Query("select t from ShravanTrack t order by t.sequenceNo")
    List<ShravanTrack> findAllInOrder(Pageable pageable);

    @Query("select coalesce(max(t.sequenceNo), 0) from ShravanTrack t")
    int findMaxSequenceNo();
}
