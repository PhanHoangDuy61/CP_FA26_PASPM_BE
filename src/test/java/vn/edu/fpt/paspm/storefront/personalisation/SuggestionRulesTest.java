package vn.edu.fpt.paspm.storefront.personalisation;

import static org.junit.jupiter.api.Assertions.*;
import static vn.edu.fpt.paspm.storefront.personalisation.SuggestionRules.*;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;

class SuggestionRulesTest {
    private final Map<Integer, Item> items = new HashMap<>();
    private final List<Group> groups = new ArrayList<>();
    private List<Integer> cart = List.of(), viewed = List.of(1);
    private List<Purchase> purchases = List.of();

    SuggestionRulesTest() {
        for (int i=1; i<=20; i++) add(i, null, true, 1);
    }
    private void add(int id, Integer category, boolean sellable, int w) {
        items.put(id, new Item(id, "P"+id, category, "Coffee", sellable, BigDecimal.valueOf(w), id));
    }
    private void group(int anchor, String label, int count, Integer... ids) {
        groups.add(new Group(List.of(ids), anchor, label, count, groups.size()));
    }
    private Result run() { return suggest(items, groups, cart, viewed, purchases, true); }
    private List<Integer> ids() { return run().forYou().stream().map(Pick::id).toList(); }

    @Test void stockIsPerTargetAndEvidenceRequiresBothLabelAndFiveBaskets() {
        add(1,null,false,1);
        add(4,null,false,1);
        group(0,"HYBRID",4,1,2,4);
        group(0,"BEHAVIOR",5,1,3);
        group(0,"BUSINESS",9,1,5);
        assertEquals(List.of(3,2,5),ids());
        assertEquals(List.of("Bought together with P1","Picked by the store to go with P1",
                "Picked by the store to go with P1"),run().forYou().stream().map(Pick::reason).toList());
        items.remove(1);
        assertTrue(ids().isEmpty());
    }

    @Test void directionInterestAndLimitsApplyBeforeTheSectionIsFilled() {
        cart=List.of(1,2);
        group(3,"HYBRID",9,1,3);
        group(0,"HYBRID",8,1,4,5,6,7);
        group(0,"BUSINESS",2,1,2,8);
        assertEquals(List.of(8,4,5),ids());
        group(0,"HYBRID",8,2,9,10,11,12);
        group(0,"HYBRID",8,13,14,15,16);
        viewed=List.of(13);
        assertEquals(List.of(8,4,5,9,10,11,14,15),ids());
    }

    @Test void excludedIdsBeyondTheStartingLimitAndUnknownIds() {
        cart=java.util.stream.IntStream.rangeClosed(1,11).boxed().toList();
        viewed=List.of(12,999);
        group(0,"HYBRID",8,1,11,12,13);
        group(0,"HYBRID",8,11,14);
        assertEquals(List.of(13),ids());
    }
    @Test void fallbackNeedsASellableReferenceAndEvidenceInTheRightDirection() {
        for (int i=1;i<=5;i++) add(i,1,i!=2,1);
        group(0,"HYBRID",8,1,2);
        group(0,"HYBRID",8,2,6);
        group(7,"HYBRID",8,3,7);
        group(0,"HYBRID",4,4,8);
        group(5,"BEHAVIOR",5,5,9,10,11);
        assertEquals(List.of(9,10,5,4),ids());
        assertEquals("Bought together with P5, another Coffee product",run().forYou().get(0).reason());
        assertEquals("Also in Coffee",run().forYou().get(2).reason());
        assertEquals(3,suggest(items,groups,cart,viewed,purchases,false).forYou().size());
        items.remove(5);
        assertEquals(List.of(4,3),ids());
    }

    @Test void eachReasonHasATypeAndTheFactsOfItsSentence() {
        for (int i=1;i<=5;i++) add(i,1,true,1);
        group(0,"HYBRID",8,1,6);
        group(0,"BUSINESS",8,1,7);
        group(5,"BEHAVIOR",5,5,9);
        viewed=List.of(1);
        purchases=List.of(new Purchase(10,1));
        assertEquals(List.of(new Reason(ReasonType.BOUGHT_TOGETHER,"P1",null,null),
                new Reason(ReasonType.STORE_PICK,"P1",null,null),
                new Reason(ReasonType.SAME_CATEGORY,"Coffee",null,null),
                new Reason(ReasonType.SAME_CATEGORY,"Coffee",null,null)),run().forYou().stream().map(Pick::why).toList());
        assertEquals(new Reason(ReasonType.BOUGHT_BEFORE,null,null,1),run().buyAgain().get(0).why());
        assertEquals("Bought 1 time",run().buyAgain().get(0).reason());
        viewed=List.of(2);
        assertEquals(new Reason(ReasonType.BOUGHT_TOGETHER,"P1","Coffee",null),run().forYou().get(0).why());
        assertEquals("Bought together with P1, another Coffee product",run().forYou().get(0).reason());
    }

    @Test void broadCategoryAndFillingLimits() {
        for(int i=1;i<=10;i++) add(i,1,true,i==2?2:1);
        assertEquals(List.of(2,10,9,8),ids());
        add(11,1,true,1);
        assertTrue(ids().isEmpty());
        group(0,"HYBRID",5,1,12);
        assertEquals(List.of(12),ids());
    }

    @Test void boughtPairsBelongInBuyAgainUnlessStartedFromViewsOrCart() {
        purchases=List.of(new Purchase(2,1),new Purchase(1,3),new Purchase(3,2),new Purchase(4,1));
        add(4,null,false,1);
        group(0,"HYBRID",5,1,2);
        viewed=List.of();
        assertTrue(ids().isEmpty());
        assertEquals(List.of(1,3,2),run().buyAgain().stream().map(Pick::id).toList());
        assertEquals("Bought 3 times",run().buyAgain().get(0).reason());
        cart=List.of(1);
        assertEquals(List.of(2),ids());
        assertEquals(List.of(3),run().buyAgain().stream().map(Pick::id).toList());
        assertEquals(List.of(3),suggest(items,groups,cart,viewed,purchases,false).buyAgain().stream().map(Pick::id).toList());
    }
    @Test void viewedPurchasesStayInBuyAgainButNeverInForYou() {
        purchases = List.of(new Purchase(1,2));
        viewed = List.of(1,2);
        group(0,"HYBRID",5,1,2);
        assertTrue(ids().isEmpty());
        assertEquals(List.of(new Pick(1,0,new Reason(ReasonType.BOUGHT_BEFORE,null,null,2))), run().buyAgain());
        cart = List.of(1);
        assertTrue(run().buyAgain().isEmpty());
    }

    @Test void onlyDirectTargetCutByAnotherStartsCapAllowsRelatedFallback() {
        cart=List.of(1);
        viewed=List.of(2);
        add(2,1,true,1);
        add(7,1,true,1);
        group(0,"HYBRID",5,1,3,4,5,6);
        group(0,"BEHAVIOR",5,2,6);
        group(0,"HYBRID",5,7,8);
        assertEquals(List.of(3,4,5,8),ids());
        assertEquals(2,run().forYou().get(3).level());
        group(0,"HYBRID",5,2,3);
        assertEquals(List.of(3,4,5,7),ids());
        assertEquals(3,run().forYou().get(3).level());
    }

    @Test void hiddenCartLineDoesNotUseASlotAndDisabledRepeatStillProtectsPastPurchases() {
        cart=java.util.stream.IntStream.rangeClosed(1,11).boxed().toList();
        items.remove(1);
        group(0,"HYBRID",5,11,12);
        assertEquals(List.of(12),ids());
        add(2,1,true,1);
        add(14,1,true,1);
        purchases=List.of(new Purchase(14,1));
        assertEquals(List.of(12),suggest(items,groups,cart,viewed,purchases,true).forYou().stream().map(Pick::id).toList());
    }

    @Test void fallbackUsesUnplacedDirectThenStrongForwardEvidenceAndNeverCartTargets() {
        add(1, 1, true, 1);
        add(2, 1, true, 1);
        var direct = new Group(List.of(1,3),1,"STORE",0,0);
        var borrowed = new Group(List.of(2,4),2,"BEHAVIOR",5,1);
        var all = List.of(direct,borrowed,new Group(List.of(2,5),2,"HYBRID",4,2),
                new Group(List.of(2,6),6,"BEHAVIOR",7,3));
        assertEquals(List.of(3,4), fallback(items,List.of(direct),all,List.of(1),List.of(),true));
        assertEquals(List.of(), fallback(items,List.of(),all,List.of(1),List.of(4),true));
        add(2, 1, false, 1);
        assertEquals(List.of(), fallback(items,List.of(),all,List.of(1),List.of(),true));
        add(2, 1, true, 1);
        for (int i=7; i<=20; i++) add(i, 2, true, 1);
        assertEquals(List.of(3,4), fallback(items,List.of(direct),all,List.of(1),List.of(),true));
        for (int i=7; i<=20; i++) add(i, 1, true, 1);
        assertEquals(List.of(3), fallback(items,List.of(direct),all,List.of(1),List.of(),true));
    }

    @Test void fallbackBorrowsAtExactlyHalf() {
        for (int i = 1; i <= 10; i++) add(i, 1, true, 1);
        for (int i = 11; i <= 20; i++) add(i, 2, true, 1);
        var source = new Group(List.of(2, 11), 2, "BEHAVIOR", 5, 1);
        assertEquals(List.of(11), fallback(items, List.of(), List.of(source), List.of(1), List.of(), true));
    }
}
