/*
 * Hotel Reservation System (Java, OOP + File I/O)
 * ------------------------------------------------
 * Search, book and manage hotel rooms.
 *
 *   - Room categories : Standard / Deluxe / Suite (abstract Room + 3 subclasses)
 *   - Reservations    : create, view details, cancel (with refund policy)
 *   - Payments        : simulated Card (Luhn check) and UPI payments, refunds
 *   - Persistence     : plain-text files in ./hotel_data (rooms, reservations, payments)
 *
 * Run (Java 11+):   java HotelReservationSystem.java
 * Or compile:       javac HotelReservationSystem.java && java HotelReservationSystem
 */

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

// =====================================================================
//  Command-line interface
// =====================================================================
public class HotelReservationSystem {

    private static final Scanner IN = new Scanner(System.in);

    private static final String MENU =
            "\n==============================\n"
          + "   HOTEL RESERVATION SYSTEM\n"
          + "==============================\n"
          + " 1. Search available rooms\n"
          + " 2. Book a room\n"
          + " 3. View booking details\n"
          + " 4. My bookings (by phone)\n"
          + " 5. Cancel a booking\n"
          + " 0. Exit\n";

    public static void main(String[] args) {
        HotelSystem hotel = new HotelSystem(new FileStore("hotel_data"), new PaymentProcessor());
        try {
            while (true) {
                System.out.print(MENU);
                String choice = ask("Choose", null);
                switch (choice) {
                    case "1": doSearch(hotel); break;
                    case "2": doBook(hotel); break;
                    case "3": doView(hotel); break;
                    case "4": doMyBookings(hotel); break;
                    case "5": doCancel(hotel); break;
                    case "0": System.out.println("Goodbye!"); return;
                    default:  System.out.println("  ! Invalid choice.");
                }
            }
        } catch (NoSuchElementException e) {   // Ctrl+D / end of input
            System.out.println("\nGoodbye!");
        }
    }

    // ---------- input helpers ----------
    private static String ask(String prompt, String def) {
        System.out.print(prompt + (def != null ? " [" + def + "]" : "") + ": ");
        String v = IN.nextLine().trim();
        return (v.isEmpty() && def != null) ? def : v;
    }

    private static LocalDate askDate(String prompt) {
        while (true) {
            try {
                return LocalDate.parse(ask(prompt + " (YYYY-MM-DD)", null));
            } catch (DateTimeParseException e) {
                System.out.println("  ! Please use the format YYYY-MM-DD.");
            }
        }
    }

    private static int askInt(String prompt, int def, int lo, int hi) {
        while (true) {
            String raw = ask(prompt, String.valueOf(def));
            if (raw.matches("\\d{1,6}") && Integer.parseInt(raw) >= lo && Integer.parseInt(raw) <= hi) {
                return Integer.parseInt(raw);
            }
            System.out.println("  ! Enter a number between " + lo + " and " + hi + ".");
        }
    }

    private static String askCategory() {
        String raw = ask("Category (Standard/Deluxe/Suite, blank = any)", "");
        return RoomFactory.normalise(raw);   // null if blank / unknown
    }

    private static void printRooms(List<Room> rooms) {
        if (rooms.isEmpty()) {
            System.out.println("\n  No rooms available for those dates / criteria.");
            return;
        }
        System.out.println("\n  " + rooms.size() + " room(s) available:");
        rooms.forEach(r -> System.out.println("    " + r));
    }

    // ---------- menu actions ----------
    private static void doSearch(HotelSystem hotel) {
        LocalDate in = askDate("Check-in"), out = askDate("Check-out");
        int guests = askInt("Number of guests", 1, 1, 4);
        try {
            printRooms(hotel.search(in, out, askCategory(), guests));
        } catch (IllegalArgumentException e) {
            System.out.println("  ! " + e.getMessage());
        }
    }

    private static void doBook(HotelSystem hotel) {
        LocalDate in = askDate("Check-in"), out = askDate("Check-out");
        int guests = askInt("Number of guests", 1, 1, 4);
        List<Room> rooms;
        try {
            rooms = hotel.search(in, out, askCategory(), guests);
        } catch (IllegalArgumentException e) {
            System.out.println("  ! " + e.getMessage());
            return;
        }
        printRooms(rooms);
        if (rooms.isEmpty()) return;

        int number = askInt("Room number to book", rooms.get(0).getNumber(), 100, 999);
        Room room = rooms.stream().filter(r -> r.getNumber() == number).findFirst().orElse(null);
        if (room == null) {
            System.out.println("  ! That room is not in the list above.");
            return;
        }
        String name = ask("Guest name", null), phone = ask("Phone number", null);
        if (name.isEmpty() || phone.isEmpty()) {
            System.out.println("  ! Name and phone are required.");
            return;
        }

        Reservation res;
        try {
            res = hotel.reserve(name, phone, room, in, out, guests);
        } catch (IllegalArgumentException e) {
            System.out.println("  ! " + e.getMessage());
            return;
        }

        System.out.println("\n  Room held. Proceed to payment:");
        if (collectPayment(hotel, res)) {
            System.out.println("\n  BOOKING CONFIRMED");
            System.out.println(res.details());
        } else {
            hotel.abandon(res);
            System.out.println("\n  Payment failed - reservation released.");
        }
    }

    private static boolean collectPayment(HotelSystem hotel, Reservation res) {
        System.out.println("\n  Amount due: " + money(res.getTotal()));
        int attempt = 1;
        while (attempt <= HotelSystem.MAX_PAYMENT_ATTEMPTS) {
            String method = ask("Payment method (Card/UPI)", "Card").toUpperCase();
            if (method.equals("CARD")) method = "Card";
            if (!method.equals("Card") && !method.equals("UPI")) {
                System.out.println("  ! Choose Card or UPI.");
                continue;
            }
            String credential = method.equals("Card")
                    ? ask("Card number (try 4111 1111 1111 1111)", null)
                    : ask("UPI ID", null);
            PaymentResult result = hotel.pay(res, method, credential);
            System.out.println("  " + (result.success ? "OK" : "X ") + " " + result.message
                    + " (txn " + result.txnId + ")");
            if (result.success) return true;
            System.out.println("  Attempt " + attempt + "/" + HotelSystem.MAX_PAYMENT_ATTEMPTS + " failed.");
            attempt++;
        }
        return false;
    }

    private static void doView(HotelSystem hotel) {
        Reservation res = hotel.find(ask("Booking reference (e.g. HTL-AB12CD)", null));
        if (res == null) {
            System.out.println("  ! Booking not found.");
            return;
        }
        System.out.println("\n" + res.details());
        List<Payment> pays = hotel.paymentsFor(res.getRef());
        if (!pays.isEmpty()) {
            System.out.println("\n  Payments:");
            pays.forEach(p -> System.out.println("    " + p));
        }
    }

    private static void doMyBookings(HotelSystem hotel) {
        List<Reservation> items = hotel.findByPhone(ask("Phone number used for booking", null));
        if (items.isEmpty()) {
            System.out.println("  No bookings found.");
            return;
        }
        items.forEach(r -> System.out.println("  " + r.summary()));
    }

    private static void doCancel(HotelSystem hotel) {
        Reservation res = hotel.find(ask("Booking reference to cancel", null));
        if (res == null) {
            System.out.println("  ! Booking not found.");
            return;
        }
        if (!res.canCancel(LocalDate.now())) {
            System.out.println("  ! Booking is " + res.getStatus() + " and cannot be cancelled.");
            return;
        }
        System.out.println("  Refund policy: " + res.refundPercent(LocalDate.now()) + "% of "
                + money(res.getTotal()) + " (100% if 2+ days before check-in, 50% if 1 day, otherwise none).");
        if (!ask("Confirm cancellation? (y/n)", "n").equalsIgnoreCase("y")) return;
        try {
            int refund = hotel.cancel(res.getRef());
            System.out.println("  Booking cancelled. Refund: " + money(refund));
        } catch (IllegalArgumentException e) {
            System.out.println("  ! " + e.getMessage());
        }
    }

    static String money(int amount) {
        return (amount < 0 ? "-" : "") + String.format("Rs.%,d", Math.abs(amount));
    }
}

// =====================================================================
//  Room hierarchy (categorisation)
// =====================================================================
abstract class Room {
    private final int number;

    Room(int number) { this.number = number; }

    int getNumber() { return number; }
    abstract String category();
    abstract int pricePerNight();
    abstract int capacity();
    abstract String amenities();

    int totalCost(int nights) { return pricePerNight() * nights; }

    @Override
    public String toString() {
        return String.format("Room %-4d %-9s Rs.%,6d/night  sleeps %d  [%s]",
                number, category(), pricePerNight(), capacity(), amenities());
    }
}

class StandardRoom extends Room {
    StandardRoom(int number) { super(number); }
    String category()     { return "Standard"; }
    int pricePerNight()   { return 2500; }
    int capacity()        { return 2; }
    String amenities()    { return "WiFi, TV, AC"; }
}

class DeluxeRoom extends Room {
    DeluxeRoom(int number) { super(number); }
    String category()     { return "Deluxe"; }
    int pricePerNight()   { return 4500; }
    int capacity()        { return 3; }
    String amenities()    { return "WiFi, TV, AC, Minibar, City view"; }
}

class SuiteRoom extends Room {
    SuiteRoom(int number) { super(number); }
    String category()     { return "Suite"; }
    int pricePerNight()   { return 9000; }
    int capacity()        { return 4; }
    String amenities()    { return "WiFi, TV, AC, Minibar, Living area, Bathtub"; }
}

/** Creates the right Room subclass from a category name. */
class RoomFactory {
    static Room create(int number, String category) {
        switch (category) {
            case "Standard": return new StandardRoom(number);
            case "Deluxe":   return new DeluxeRoom(number);
            case "Suite":    return new SuiteRoom(number);
            default: throw new IllegalArgumentException("Unknown category: " + category);
        }
    }

    /** "deluxe" -> "Deluxe"; returns null for blank or unknown input. */
    static String normalise(String raw) {
        for (String c : new String[]{"Standard", "Deluxe", "Suite"}) {
            if (c.equalsIgnoreCase(raw.trim())) return c;
        }
        return null;
    }
}

// =====================================================================
//  Reservation & payment models
// =====================================================================
enum ReservationStatus { PENDING, CONFIRMED, CANCELLED }

class Reservation {
    private final String ref, guestName, phone, category, createdAt;
    private final int roomNumber, guests, total;
    private final LocalDate checkIn, checkOut;
    private ReservationStatus status;

    Reservation(String ref, String guestName, String phone, int roomNumber, String category,
                LocalDate checkIn, LocalDate checkOut, int guests, int total,
                ReservationStatus status, String createdAt) {
        this.ref = ref; this.guestName = guestName; this.phone = phone;
        this.roomNumber = roomNumber; this.category = category;
        this.checkIn = checkIn; this.checkOut = checkOut; this.guests = guests;
        this.total = total; this.status = status; this.createdAt = createdAt;
    }

    String getRef() { return ref; }
    String getPhone() { return phone; }
    int getRoomNumber() { return roomNumber; }
    LocalDate getCheckIn() { return checkIn; }
    LocalDate getCheckOut() { return checkOut; }
    int getTotal() { return total; }
    ReservationStatus getStatus() { return status; }
    void setStatus(ReservationStatus s) { this.status = s; }

    int nights() { return (int) ChronoUnit.DAYS.between(checkIn, checkOut); }

    boolean isActive() { return status == ReservationStatus.PENDING || status == ReservationStatus.CONFIRMED; }

    /** True if this booking's stay overlaps [in, out). Back-to-back stays do not overlap. */
    boolean overlaps(LocalDate in, LocalDate out) {
        return checkIn.isBefore(out) && checkOut.isAfter(in);
    }

    /** Cancellation policy: 2+ days before check-in = 100%, 1 day = 50%, otherwise 0%. */
    int refundPercent(LocalDate today) {
        long daysLeft = ChronoUnit.DAYS.between(today, checkIn);
        return daysLeft >= 2 ? 100 : daysLeft == 1 ? 50 : 0;
    }

    boolean canCancel(LocalDate today) {
        return isActive() && !checkIn.isBefore(today);
    }

    String details() {
        return "  Booking Ref : " + ref + "\n"
             + "  Status      : " + status + "\n"
             + "  Guest       : " + guestName + " (" + phone + ")\n"
             + "  Room        : " + roomNumber + " - " + category + "\n"
             + "  Check-in    : " + checkIn + "\n"
             + "  Check-out   : " + checkOut + "  (" + nights() + " night(s))\n"
             + "  Guests      : " + guests + "\n"
             + "  Total       : " + HotelReservationSystem.money(total) + "\n"
             + "  Booked on   : " + createdAt;
    }

    String summary() {
        return String.format("%s  Room %d %-8s %s -> %s  %s  %s",
                ref, roomNumber, category, checkIn, checkOut,
                HotelReservationSystem.money(total), status);
    }

    // ----- file format -----
    String toLine() {
        return String.join("|", ref, FileStore.clean(guestName), FileStore.clean(phone),
                String.valueOf(roomNumber), category, checkIn.toString(), checkOut.toString(),
                String.valueOf(guests), String.valueOf(total), status.name(), createdAt);
    }

    static Reservation fromLine(String[] f) {
        return new Reservation(f[0], f[1], f[2], Integer.parseInt(f[3]), f[4],
                LocalDate.parse(f[5]), LocalDate.parse(f[6]), Integer.parseInt(f[7]),
                Integer.parseInt(f[8]), ReservationStatus.valueOf(f[9]), f[10]);
    }
}

class Payment {
    final String txnId, ref, method, reference, status, createdAt;  // status: SUCCESS, FAILED, REFUNDED
    final int amount;                                               // negative = refund

    Payment(String txnId, String ref, String method, String reference,
            int amount, String status, String createdAt) {
        this.txnId = txnId; this.ref = ref; this.method = method; this.reference = reference;
        this.amount = amount; this.status = status; this.createdAt = createdAt;
    }

    @Override
    public String toString() {
        return String.format("%s  %s  %-5s %-18s %9s  %s", createdAt, txnId, method,
                reference.isEmpty() ? "-" : reference, HotelReservationSystem.money(amount), status);
    }

    String toLine() {
        return String.join("|", txnId, ref, method, FileStore.clean(reference),
                String.valueOf(amount), status, createdAt);
    }

    static Payment fromLine(String[] f) {
        return new Payment(f[0], f[1], f[2], f[3], Integer.parseInt(f[4]), f[5], f[6]);
    }
}

class PaymentResult {
    final boolean success;
    final String txnId, message, reference;

    PaymentResult(boolean success, String txnId, String message, String reference) {
        this.success = success; this.txnId = txnId; this.message = message; this.reference = reference;
    }
}

/** Simulated payment gateway - no real money or real card data involved. */
class PaymentProcessor {
    private final Random random;
    private final double declineRate;

    PaymentProcessor() { this(new Random(), 0.05); }

    PaymentProcessor(Random random, double declineRate) {
        this.random = random;
        this.declineRate = declineRate;   // chance a valid card is declined by the "bank"
    }

    static boolean luhnOk(String number) {
        if (!number.matches("\\d{13,19}")) return false;
        int sum = 0;
        boolean dbl = false;
        for (int i = number.length() - 1; i >= 0; i--) {
            int d = number.charAt(i) - '0';
            if (dbl) { d *= 2; if (d > 9) d -= 9; }
            sum += d;
            dbl = !dbl;
        }
        return sum % 10 == 0;
    }

    static String newId(String prefix, int length) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, length).toUpperCase();
    }

    PaymentResult charge(String method, int amount, String credential) {
        String txn = newId("TXN", 10);
        if ("Card".equals(method)) {
            String number = credential.replace(" ", "");
            if (!luhnOk(number)) return new PaymentResult(false, txn, "Invalid card number.", "");
            if (random.nextDouble() < declineRate) {
                return new PaymentResult(false, txn, "Card declined by bank (simulated).", "");
            }
            return new PaymentResult(true, txn, "Card payment approved.",
                    "**** " + number.substring(number.length() - 4));
        }
        if ("UPI".equals(method)) {
            if (!credential.contains("@") || credential.length() < 5) {
                return new PaymentResult(false, txn, "Invalid UPI ID (expected name@bank).", "");
            }
            return new PaymentResult(true, txn, "UPI payment approved.", credential);
        }
        return new PaymentResult(false, txn, "Unsupported payment method.", "");
    }
}

// =====================================================================
//  Persistence layer (File I/O)
// =====================================================================
class FileStore {
    private static final int[][] SEED = {{101, 106, 0}, {201, 204, 1}, {301, 302, 2}};
    private static final String[] SEED_CATEGORY = {"Standard", "Deluxe", "Suite"};

    private final Path roomsFile, reservationsFile, paymentsFile;
    final List<Room> rooms = new ArrayList<>();
    final List<Reservation> reservations = new ArrayList<>();
    final List<Payment> payments = new ArrayList<>();

    FileStore(String directory) {
        try {
            Path dir = Paths.get(directory);
            Files.createDirectories(dir);
            roomsFile = dir.resolve("rooms.txt");
            reservationsFile = dir.resolve("reservations.txt");
            paymentsFile = dir.resolve("payments.txt");
            if (!Files.exists(roomsFile)) seedRooms();
            load();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not initialise data store", e);
        }
    }

    /** Strips the field separator and line breaks so one record always stays on one line. */
    static String clean(String s) {
        return s.replace("|", " ").replace("\r", " ").replace("\n", " ");
    }

    private void seedRooms() throws IOException {
        List<String> lines = new ArrayList<>();
        for (int[] range : SEED) {
            for (int n = range[0]; n <= range[1]; n++) lines.add(n + "|" + SEED_CATEGORY[range[2]]);
        }
        write(roomsFile, lines);
        write(reservationsFile, Collections.emptyList());
        write(paymentsFile, Collections.emptyList());
    }

    private void load() throws IOException {
        for (String[] f : read(roomsFile)) rooms.add(RoomFactory.create(Integer.parseInt(f[0]), f[1]));
        for (String[] f : read(reservationsFile)) reservations.add(Reservation.fromLine(f));
        for (String[] f : read(paymentsFile)) payments.add(Payment.fromLine(f));
    }

    private static List<String[]> read(Path p) throws IOException {
        if (!Files.exists(p)) return new ArrayList<>();
        return Files.readAllLines(p, StandardCharsets.UTF_8).stream()
                .filter(l -> !l.trim().isEmpty())
                .map(l -> l.split("\\|", -1))
                .collect(Collectors.toList());
    }

    /** Writes to a temp file then swaps it in, so a crash never leaves a half-written file. */
    private static void write(Path p, List<String> lines) throws IOException {
        Path tmp = p.resolveSibling(p.getFileName() + ".tmp");
        Files.write(tmp, lines, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, p, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    void saveReservations() {
        try {
            write(reservationsFile, reservations.stream().map(Reservation::toLine).collect(Collectors.toList()));
        } catch (IOException e) {
            throw new UncheckedIOException("Could not save reservations", e);
        }
    }

    void savePayments() {
        try {
            write(paymentsFile, payments.stream().map(Payment::toLine).collect(Collectors.toList()));
        } catch (IOException e) {
            throw new UncheckedIOException("Could not save payments", e);
        }
    }
}

// =====================================================================
//  Service layer (business rules)
// =====================================================================
class HotelSystem {
    static final int MAX_PAYMENT_ATTEMPTS = 3;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final FileStore store;
    private final PaymentProcessor processor;

    HotelSystem(FileStore store, PaymentProcessor processor) {
        this.store = store;
        this.processor = processor;
    }

    private static void validateDates(LocalDate in, LocalDate out) {
        if (in.isBefore(LocalDate.now())) throw new IllegalArgumentException("Check-in date cannot be in the past.");
        if (!out.isAfter(in)) throw new IllegalArgumentException("Check-out must be after check-in.");
    }

    private boolean isBooked(int roomNumber, LocalDate in, LocalDate out) {
        return store.reservations.stream()
                .anyMatch(r -> r.getRoomNumber() == roomNumber && r.isActive() && r.overlaps(in, out));
    }

    /** Rooms free for [in, out) that fit the party, optionally filtered by category. */
    List<Room> search(LocalDate in, LocalDate out, String category, int guests) {
        validateDates(in, out);
        return store.rooms.stream()
                .filter(r -> r.capacity() >= guests)
                .filter(r -> category == null || r.category().equals(category))
                .filter(r -> !isBooked(r.getNumber(), in, out))
                .sorted(Comparator.comparingInt(Room::pricePerNight).thenComparingInt(Room::getNumber))
                .collect(Collectors.toList());
    }

    /** Holds the room (PENDING) until payment succeeds. Availability is re-checked under a lock. */
    synchronized Reservation reserve(String guestName, String phone, Room room,
                                     LocalDate in, LocalDate out, int guests) {
        validateDates(in, out);
        if (guests > room.capacity()) {
            throw new IllegalArgumentException("Room " + room.getNumber() + " sleeps at most " + room.capacity() + ".");
        }
        if (isBooked(room.getNumber(), in, out)) {
            throw new IllegalArgumentException("Room was just booked by someone else.");
        }
        int nights = (int) ChronoUnit.DAYS.between(in, out);
        Reservation res = new Reservation(PaymentProcessor.newId("HTL-", 6), FileStore.clean(guestName),
                FileStore.clean(phone), room.getNumber(), room.category(), in, out, guests,
                room.totalCost(nights), ReservationStatus.PENDING, LocalDateTime.now().format(STAMP));
        store.reservations.add(res);
        store.saveReservations();
        return res;
    }

    synchronized PaymentResult pay(Reservation res, String method, String credential) {
        PaymentResult result = processor.charge(method, res.getTotal(), credential);
        store.payments.add(new Payment(result.txnId, res.getRef(), method, result.reference,
                res.getTotal(), result.success ? "SUCCESS" : "FAILED", LocalDateTime.now().format(STAMP)));
        store.savePayments();
        if (result.success) {
            res.setStatus(ReservationStatus.CONFIRMED);
            store.saveReservations();
        }
        return result;
    }

    /** Releases the room when payment could not be completed. */
    synchronized void abandon(Reservation res) {
        res.setStatus(ReservationStatus.CANCELLED);
        store.saveReservations();
    }

    /** Cancels a booking and returns the refund amount (0 if unpaid or too late). */
    synchronized int cancel(String ref) {
        Reservation res = find(ref);
        if (res == null) throw new IllegalArgumentException("No booking found with that reference.");
        if (!res.canCancel(LocalDate.now())) {
            throw new IllegalArgumentException("Booking is " + res.getStatus() + " and cannot be cancelled.");
        }
        Payment paid = store.payments.stream()
                .filter(p -> p.ref.equals(res.getRef()) && p.status.equals("SUCCESS"))
                .findFirst().orElse(null);
        int refund = (paid == null) ? 0 : res.getTotal() * res.refundPercent(LocalDate.now()) / 100;

        res.setStatus(ReservationStatus.CANCELLED);
        store.saveReservations();
        if (refund > 0) {
            store.payments.add(new Payment(PaymentProcessor.newId("RFD", 10), res.getRef(), paid.method,
                    paid.reference, -refund, "REFUNDED", LocalDateTime.now().format(STAMP)));
            store.savePayments();
        }
        return refund;
    }

    Reservation find(String ref) {
        String key = ref.trim().toUpperCase();
        return store.reservations.stream().filter(r -> r.getRef().equals(key)).findFirst().orElse(null);
    }

    List<Reservation> findByPhone(String phone) {
        return store.reservations.stream()
                .filter(r -> r.getPhone().equals(phone.trim()))
                .sorted(Comparator.comparing(Reservation::getCheckIn))
                .collect(Collectors.toList());
    }

    List<Payment> paymentsFor(String ref) {
        return store.payments.stream().filter(p -> p.ref.equals(ref)).collect(Collectors.toList());
    }
}
