package com.fairyringorganizer;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javax.inject.Inject;

/**
 * Observes the actual Jagex Favorites membership without changing it or invoking heart actions.
 * A membership change must be seen twice before it is committed locally, which avoids treating
 * an asynchronously-building interface as a series of favorite/unfavorite transitions.
 */
public class FairyRingFavoriteStateService
{
    private static final int REQUIRED_IDENTICAL_OBSERVATIONS = 2;

    private final FairyRingOrderService orderService;
    private Set<String> committed;
    private Set<String> candidate;
    private int candidateObservations;

    @Inject
    public FairyRingFavoriteStateService(FairyRingOrderService orderService)
    {
        this.orderService = orderService;
    }

    public boolean observe(List<String> favoriteCodes)
    {
        Set<String> current = normalize(favoriteCodes);

        if (committed != null && committed.equals(current))
        {
            candidate = null;
            candidateObservations = 0;
            return false;
        }

        if (candidate != null && candidate.equals(current))
        {
            candidateObservations++;
        }
        else
        {
            candidate = current;
            candidateObservations = 1;
        }

        if (candidateObservations < REQUIRED_IDENTICAL_OBSERVATIONS)
        {
            return false;
        }

        boolean changedOrder = false;
        if (committed == null)
        {
            // First stable view is only a baseline; existing favorites are not "new".
            committed = new LinkedHashSet<>(candidate);
        }
        else
        {
            List<String> newlyFavorited = new ArrayList<>();
            for (String code : candidate)
            {
                if (!committed.contains(code))
                {
                    newlyFavorited.add(code);
                }
            }

            if (!newlyFavorited.isEmpty())
            {
                orderService.appendFavoritesToBottom(new ArrayList<>(candidate), newlyFavorited);
                changedOrder = true;
            }
            committed = new LinkedHashSet<>(candidate);
        }

        candidate = null;
        candidateObservations = 0;
        return changedOrder;
    }

    public void reset()
    {
        committed = null;
        candidate = null;
        candidateObservations = 0;
    }

    private static Set<String> normalize(List<String> codes)
    {
        Set<String> result = new LinkedHashSet<>();
        if (codes == null)
        {
            return result;
        }

        for (String code : codes)
        {
            String normalized = FairyRingOrderService.normalizeCode(code);
            if (FairyRingDestination.isValidCode(normalized))
            {
                result.add(normalized);
            }
        }
        return result;
    }
}
