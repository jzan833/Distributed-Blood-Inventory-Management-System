package com.redhope.service;

import com.redhope.dto.request.PublicFacilityForm;
import com.redhope.entity.Hospital;
import com.redhope.entity.User;
import com.redhope.enums.*;
import com.redhope.repository.*;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Verified public facility facts are separate from app participation, requests and stock. */
@Service @Transactional
public class PublicDirectoryService {
    public record Facility(long id,String name,String city,String region,String township,String address,String phone,
            java.math.BigDecimal latitude,java.math.BigDecimal longitude,String verificationMethod,String sourceName,
            String sourceUrl,String verificationNote,LocalDateTime verifiedAt,String state,Long partnerHospitalId,
            String partnerHospitalName,String partnerConfirmationNote,Double distanceKm) {
        public String mapUrl() {
            String query = latitude != null && longitude != null
                    ? latitude.toPlainString() + "," + longitude.toPlainString()
                    : name + ", " + address + ", " + township + ", " + region;
            return "https://www.google.com/maps/search/?api=1&query="+URLEncoder.encode(query,StandardCharsets.UTF_8);
        }
        public String displayStatus() { return partnerHospitalId==null?(developmentFixture(this)?"DIRECTORY_TESTING":"PUBLIC_DIRECTORY"):partnerHospitalName==null?"PARTNER_SUSPENDED":"PARTNER"; }
        public String mapQuery() { return mapUrl(); }
        // Exact facility identity only; a generic hospital must never inherit another facility's photo.
        private String photoKey() {
            if ("Pyin Oo Lwin General Hospital".equals(name) && "Mandalay".equals(region)) return "pyin-oo-lwin.jpeg";
            String n=name==null?"":name.trim().toLowerCase(Locale.ROOT);
            String r=region==null?"":region.trim().toLowerCase(Locale.ROOT);
            if(n.equals("yangon general hospital") && r.equals("yangon")) return "yangon-general";
            if(n.equals("mandalay general hospital") && r.equals("mandalay")) return "mandalay-general";
            if(n.equals("nay pyi taw general hospital") && r.equals("nay pyi taw")) return "nay-pyi-taw-general";
            if(n.equals("west yangon general hospital") && r.equals("yangon")) return "west-yangon-general";
            if(n.equals("yangon children's hospital") && r.equals("yangon")) return "yangon-children";
            if (n.equals("sao san tun general hospital") && r.equals("shan")) return "shan.jpeg";
            if (n.equals("bago general hospital") && r.equals("bago")) return "bago.jpeg";
            if (n.equals("magway general hospital") && r.equals("magway")) return "magway.jpeg";
            if (n.equals("sittwe general hospital") && r.equals("rakhine")) return "sittwe.jpeg";
            if (n.equals("myitkyina general hospital") && r.equals("kachin")) return "kachin.jpeg";
            if (n.equals("hpa-an general hospital") && r.equals("kayin")) return "hpaan.jpeg";
            return null;
        }
        public String photoPath() { String key=photoKey();return key==null?null:"/images/hospitals/"+key+(key.endsWith(".jpeg") ? "" : ".webp"); }
        public String photoCredit() {
            if ("pyin-oo-lwin.jpeg".equals(photoKey())) return "VFMatch";
            return switch(Objects.toString(photoKey(),"")) {
                case "yangon-general" -> "Hintha · Public domain";
                case "nay-pyi-taw-general" -> "DiverDave · CC BY 3.0";
                case "west-yangon-general" -> "Sky89 · CC BY-SA 3.0";
                case "yangon-children" -> "Catherineduff · CC BY-SA 3.0";
                case "mandalay-general" -> "Kantabon · CC BY-SA 4.0";
                case "shan.jpeg" -> "Myanmar International TV";
                case "bago.jpeg" -> "Eleven Media";
                case "magway.jpeg" -> "VFMatch";
                case "sittwe.jpeg" -> "Article 25";
                case "kachin.jpeg" -> "MOI · IPRD";
                case "hpaan.jpeg" -> "Kayin State Government";
                default -> "";
            };
        }
        public String photoCreditUrl() {
            if ("pyin-oo-lwin.jpeg".equals(photoKey())) return "https://vfmatch.org/explore/facilities/604fd4808ed7f30082f102c1";
            return switch(Objects.toString(photoKey(),"")) {
                case "shan.jpeg" -> "https://www.myanmaritv.com/news/providing-surgical-treatments-surgical-treatments-cleft-lip-and-palate-provided";
                case "bago.jpeg" -> "https://news-eleven.com/article/153366";
                case "magway.jpeg" -> "https://vfmatch.org/explore/facilities/62c0176be661c00016ae414b";
                case "sittwe.jpeg" -> "https://www.article-25.org/our-work/sittwe-hospital-myanmar";
                case "kachin.jpeg" -> "https://www.moi.gov.mm/iprd/news/30182";
                case "hpaan.jpeg" -> "https://www.kayinstate.gov.mm/news/%E1%80%95%E1%80%BC%E1%80%8A%E1%80%BA%E1%80%94%E1%80%9A%E1%80%BA%E1%80%95%E1%80%BC%E1%80%8A%E1%80%BA%E1%80%9E%E1%80%B0%E1%80%B7%E1%80%86%E1%80%B1%E1%80%B8%E1%80%9B%E1%80%AF%E1%80%B6%E1%80%80%E1%80%BC%E1%80%AE%E1%80%B8%E1%80%98%E1%80%AC%E1%80%B8%E1%80%A1%E1%80%B6%E1%80%95%E1%80%BC%E1%80%84%E1%80%BA%E1%80%95%E1%80%9C%E1%80%B0%E1%80%94%E1%80%AC%E1%80%94%E1%80%BE%E1%80%84%E1%80%B7%E1%80%BA%E1%80%A1%E1%80%9B%E1%80%B1%E1%80%B8%E1%80%95%E1%80%B1%E1%80%AB%E1%80%BA%E1%80%8C%E1%80%AC%E1%80%94%E1%81%82%E1%80%91%E1%80%95%E1%80%BA%E1%80%90%E1%80%AD%E1%80%AF%E1%80%B8%E1%80%81%E1%80%BB%E1%80%B2%E1%80%B7%E1%80%86%E1%80%B1%E1%80%AC%E1%80%84%E1%80%BA%E1%80%9E%E1%80%85%E1%80%BA%E1%80%96%E1%80%BD%E1%80%84%E1%80%B7%E1%80%BA%E1%80%9C%E1%80%BE%E1%80%85%E1%80%BA";
                case "yangon-general" -> "https://commons.wikimedia.org/wiki/File:General_Hospital,_Yangon.jpg";
                case "nay-pyi-taw-general" -> "https://commons.wikimedia.org/wiki/File:Naypyitaw_Hospital.jpg";
                case "west-yangon-general" -> "https://commons.wikimedia.org/wiki/File:West_Yangon_General_Hospital.jpg";
                case "yangon-children" -> "https://commons.wikimedia.org/wiki/File:Yangonchild.jpg";
                case "mandalay-general" -> "https://commons.wikimedia.org/wiki/File:MGH_Compound.jpg";
                default -> "";
            };
        }
    }
    private final JdbcTemplate jdbc; private final UserRepository users; private final HospitalRepository hospitals; private final Clock clock;
    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager entityManager;
    @org.springframework.beans.factory.annotation.Autowired
    public PublicDirectoryService(JdbcTemplate jdbc,UserRepository users,HospitalRepository hospitals) { this(jdbc,users,hospitals,Clock.systemDefaultZone()); }
    PublicDirectoryService(JdbcTemplate jdbc,UserRepository users,HospitalRepository hospitals,Clock clock) { this.jdbc=jdbc;this.users=users;this.hospitals=hospitals;this.clock=clock; }
    private LocalDateTime now(){return LocalDateTime.now(clock);}
    private long adminId(User actor) {
        if(actor==null || actor.getId()==null) throw new AccessDeniedException("Active super admin required.");
        User current=users.findLockedById(actor.getId()).orElseThrow(()->new AccessDeniedException("Account unavailable."));
        if(entityManager!=null) entityManager.refresh(current,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        if(current.getRole()!=Role.ROLE_SUPER_ADMIN || current.getStatus()!=UserStatus.ACTIVE) throw new AccessDeniedException("Active super admin required.");
        return current.getId();
    }
    public long save(Long id,PublicFacilityForm form,User actor) {
        long actorId=adminId(actor);validate(form);
        String partnerNote=null;Long partnerId=null;LocalDateTime partnerAt=null;Long partnerActor=null;
        if(form.isPartner()) {
            if(form.getPartnerHospitalId()==null || form.getPartnerConfirmationNote()==null || form.getPartnerConfirmationNote().isBlank() || form.getPartnerConfirmationNote().trim().length()>500)
                throw new IllegalArgumentException("Confirm a signed partnership and select its active hospital account.");
            Hospital h=hospitals.findLockedById(form.getPartnerHospitalId()).orElseThrow(()->new IllegalArgumentException("Partner hospital account not found."));
            if(entityManager!=null) entityManager.refresh(h,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
            if(h.getStatus()!=HospitalStatus.ACTIVE) throw new IllegalArgumentException("A suspended hospital cannot be marked as a current partner.");
            partnerNote=form.getPartnerConfirmationNote().trim();partnerId=h.getId();partnerAt=now();partnerActor=actorId;
        }
        if(id==null) {
            jdbc.update("INSERT INTO public_facilities (name,city,region,township,address,phone,latitude,longitude,verification_method,source_name,source_url,verification_note,verified_by,verified_at,directory_state,partner_hospital_id,partner_confirmation_note,partner_confirmed_by,partner_confirmed_at,created_by,updated_by,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    trim(form.getName()),optional(form.getCity()),trim(form.getRegion()),trim(form.getTownship()),trim(form.getAddress()),trim(form.getPhone()),form.getLatitude(),form.getLongitude(),form.getVerificationMethod(),optional(form.getSourceName()),optional(form.getSourceUrl()),trim(form.getVerificationNote()),actorId,now(),form.isArchived()?"ARCHIVED":"PUBLISHED",partnerId,partnerNote,partnerActor,partnerAt,actorId,actorId,now(),now());
            long created = Objects.requireNonNull(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class));
            syncDestination(created);
            AdminActivity.record(jdbc, actorId, form.isArchived() ? "DIRECTORY_ARCHIVED" : "DIRECTORY_PUBLISHED", created, form.getVerificationMethod());
            return created;
        }
        var old=jdbc.query("SELECT id FROM public_facilities WHERE id=? FOR UPDATE",(rs,n)->rs.getLong(1),id);
        if(old.isEmpty()) throw new IllegalArgumentException("Directory entry not found.");
        jdbc.update("UPDATE public_facilities SET name=?,city=?,region=?,township=?,address=?,phone=?,latitude=?,longitude=?,verification_method=?,source_name=?,source_url=?,verification_note=?,verified_by=?,verified_at=?,directory_state=?,partner_hospital_id=?,partner_confirmation_note=?,partner_confirmed_by=?,partner_confirmed_at=?,updated_by=?,updated_at=?,version=version+1 WHERE id=?",
                trim(form.getName()),optional(form.getCity()),trim(form.getRegion()),trim(form.getTownship()),trim(form.getAddress()),trim(form.getPhone()),form.getLatitude(),form.getLongitude(),form.getVerificationMethod(),optional(form.getSourceName()),optional(form.getSourceUrl()),trim(form.getVerificationNote()),actorId,now(),form.isArchived()?"ARCHIVED":"PUBLISHED",partnerId,partnerNote,partnerActor,partnerAt,actorId,now(),id);
        syncDestination(id);
        AdminActivity.record(jdbc, actorId, form.isArchived() ? "DIRECTORY_ARCHIVED" : "DIRECTORY_PUBLISHED", id, form.getVerificationMethod());
        return id;
    }

    // Reuse the same owner on edits. Partnership is confirmed separately by an administrator.
    private void syncDestination(long id) {
        jdbc.update("""
                INSERT INTO hospitals (directory_facility_id, name, city, region, township, address,
                                       contact_phone, status, created_at, updated_at, version)
                SELECT f.id, f.name, COALESCE(f.city, f.township), f.region, f.township, f.address,
                       f.phone, 'PENDING', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), 0
                FROM public_facilities f
                WHERE f.id = ? AND f.partner_hospital_id IS NULL AND
                """ + HospitalRepository.PUBLISHED + """
                AND NOT EXISTS (SELECT 1 FROM hospitals h WHERE h.directory_facility_id = f.id
                    OR (h.name = f.name AND h.city = COALESCE(f.city, f.township)))
                """, id);
        jdbc.update("""
                UPDATE hospitals h JOIN public_facilities f ON f.id = h.directory_facility_id
                SET h.name = f.name, h.city = COALESCE(f.city, f.township), h.region = f.region,
                    h.township = f.township, h.address = f.address, h.contact_phone = f.phone,
                    h.updated_at = CURRENT_TIMESTAMP(6), h.version = h.version + 1
                WHERE f.id = ? AND h.status = 'PENDING'
                """, id);
    }

    private void validate(PublicFacilityForm f) {
        if(f==null) throw new IllegalArgumentException("Facility details are required.");
        if(!Set.of("OFFICIAL_SOURCE","DIRECT_FACILITY").contains(Objects.toString(f.getVerificationMethod(),""))) throw new IllegalArgumentException("Choose an official-source or direct-facility verification method.");
        if((f.getLatitude()==null)!=(f.getLongitude()==null)) throw new IllegalArgumentException("Enter both coordinates or leave both blank.");
        if(f.getLatitude()!=null && (f.getLatitude().doubleValue()<-90 || f.getLatitude().doubleValue()>90 || f.getLongitude().doubleValue()<-180 || f.getLongitude().doubleValue()>180)) throw new IllegalArgumentException("Coordinates are out of range.");
        if("OFFICIAL_SOURCE".equals(f.getVerificationMethod())) { required(f.getSourceName(),200,"Source name");https(f.getSourceUrl()); }
        else if(f.getSourceUrl()!=null && !f.getSourceUrl().isBlank()) https(f.getSourceUrl());
        required(f.getVerificationNote(),500,"Verification note");
        for(String v:new String[]{f.getName(),f.getRegion(),f.getTownship(),f.getAddress(),f.getPhone()}) if(v==null || v.isBlank()) throw new IllegalArgumentException("Required facility details are missing.");
        if(!f.getPhone().trim().matches("[+0-9() .-]{3,30}"))throw new IllegalArgumentException("Enter a valid facility phone number.");
        if(f.getName().trim().length()>255||f.getRegion().trim().length()>100||f.getTownship().trim().length()>100||f.getAddress().trim().length()>500||(f.getCity()!=null&&f.getCity().trim().length()>100))throw new IllegalArgumentException("Facility details exceed the allowed length.");
    }
    static String https(String value) {
        try { URI u=URI.create(value.trim());if(!"https".equalsIgnoreCase(u.getScheme()) || u.getHost()==null || u.getUserInfo()!=null) throw new IllegalArgumentException();return u.toASCIIString(); }
        catch(RuntimeException ex) { throw new IllegalArgumentException("Use a valid HTTPS official-source URL."); }
    }
    private static String trim(String v){return v.trim();} private static String optional(String v){return v==null||v.isBlank()?null:v.trim();}
    private static void required(String v,int max,String label){if(v==null||v.isBlank()||v.trim().length()>max)throw new IllegalArgumentException(label+" is required and must be at most "+max+" characters.");}
    private static boolean developmentFixture(Facility f){
        return (Objects.toString(f.name(),"")+" "+Objects.toString(f.region(),"")+" "+Objects.toString(f.verificationNote(),"")).toLowerCase(Locale.ROOT).matches(".*\\b(synthetic|t11|fixture)\\b.*");
    }
    public List<Facility> search(String region,String township,String query,Double latitude,Double longitude) {
        region=optional(region);township=optional(township);query=optional(query);
        if((latitude==null)!=(longitude==null)) throw new IllegalArgumentException("Location permission did not return a complete coordinate pair.");
        boolean nearby=latitude!=null;
        if(nearby && (!Double.isFinite(latitude)||!Double.isFinite(longitude)||latitude<-90||latitude>90||longitude<-180||longitude>180)) throw new IllegalArgumentException("Location coordinates are out of range.");
        if(query!=null&&query.length()>100)throw new IllegalArgumentException("Search text must be 100 characters or fewer.");
        String pattern=query==null?null:literalLike(query);
        String sql="SELECT f.*,h.name partner_name FROM public_facilities f LEFT JOIN hospitals h ON h.id=f.partner_hospital_id AND h.status='ACTIVE' WHERE " + HospitalRepository.PUBLISHED + " AND (? IS NULL OR LOWER(TRIM(f.region))=LOWER(?) OR f.region_my=?) AND (? IS NULL OR LOWER(TRIM(f.township))=LOWER(?) OR f.township_my=?) AND (? IS NULL OR LOWER(CONCAT_WS(' ',f.name,f.city,f.township,f.region,f.name_my,f.city_my,f.township_my,f.region_my)) LIKE LOWER(?) ESCAPE '!')"+
                (nearby?" AND f.latitude IS NOT NULL AND f.longitude IS NOT NULL":"")+" ORDER BY f.name LIMIT "+(nearby?1000:100);
        Object[] args={region,region,region,township,township,township,pattern,pattern};
        List<Facility> stored=jdbc.query(sql,(rs,n)->map(rs,false),args);
        List<Facility> results=new ArrayList<>(stored);
        // Clearly named development fixtures remain available in the admin directory.
        results.removeIf(PublicDirectoryService::developmentFixture);
        results.sort(Comparator.comparing(Facility::name));
        if(nearby) return results.stream().map(f->new AbstractMap.SimpleImmutableEntry<>(f,distance(latitude,longitude,f.latitude().doubleValue(),f.longitude().doubleValue())))
                .sorted(Map.Entry.comparingByValue()).limit(100).map(e->withDistance(e.getKey(),e.getValue())).toList();
        return results;
    }
    static String literalLike(String value) { return "%"+value.replace("!","!!").replace("%","!%").replace("_","!_")+"%"; }
    private static double distance(double a,double b,double c,double d) { double r=6371, p=Math.toRadians(c-a),q=Math.toRadians(d-b);double x=Math.sin(p/2)*Math.sin(p/2)+Math.cos(Math.toRadians(a))*Math.cos(Math.toRadians(c))*Math.sin(q/2)*Math.sin(q/2);return 2*r*Math.atan2(Math.sqrt(x),Math.sqrt(1-x)); }
    private static Facility withDistance(Facility f,double km){return new Facility(f.id(),f.name(),f.city(),f.region(),f.township(),f.address(),f.phone(),f.latitude(),f.longitude(),f.verificationMethod(),f.sourceName(),f.sourceUrl(),f.verificationNote(),f.verifiedAt(),f.state(),f.partnerHospitalId(),f.partnerHospitalName(),f.partnerConfirmationNote(),km);}
    private static LocalDateTime time(ResultSet rs,String n)throws SQLException{var t=rs.getTimestamp(n);return t==null?null:t.toLocalDateTime();}
    private static Facility map(ResultSet rs, boolean admin) throws SQLException {
        // Imported notes are public. Administrator edits and partnership evidence are private.
        boolean imported = rs.getObject("catalogue_id") != null && rs.getObject("updated_by") == null;
        return new Facility(rs.getLong("id"), rs.getString("name"), rs.getString("city"),
                rs.getString("region"), rs.getString("township"), rs.getString("address"), rs.getString("phone"),
                rs.getBigDecimal("latitude"), rs.getBigDecimal("longitude"), rs.getString("verification_method"),
                rs.getString("source_name"), rs.getString("source_url"),
                admin || imported ? rs.getString("verification_note") : null, time(rs, "verified_at"),
                rs.getString("directory_state"), rs.getObject("partner_hospital_id", Long.class),
                rs.getString("partner_name"), admin ? rs.getString("partner_confirmation_note") : null, null);
    }
    public List<Facility> adminList(User actor){adminId(actor);return jdbc.query("SELECT f.*,h.name partner_name FROM public_facilities f LEFT JOIN hospitals h ON h.id=f.partner_hospital_id ORDER BY f.directory_state,f.name LIMIT 500",(rs,n)->map(rs,true));}
    public Facility publicFacility(long id){
        String key = id < 0 ? "f.catalogue_id" : "f.id";
        var rows = jdbc.query("SELECT f.*,h.name partner_name FROM public_facilities f " +
                "LEFT JOIN hospitals h ON h.id=f.partner_hospital_id AND h.status='ACTIVE' WHERE " +
                key + "=? AND " + HospitalRepository.PUBLISHED, (rs,n)->map(rs,false),id);
        if(rows.isEmpty()||developmentFixture(rows.get(0)))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND);return rows.get(0);
    }
    public List<Hospital> partnerOptions(User actor){adminId(actor);return hospitals.findByStatusOrderByNameAsc(HospitalStatus.ACTIVE);}
    public List<Facility> gallery(){return search(null,null,null,null,null);}
    public PublicFacilityForm editForm(long id,User actor) {
        adminId(actor);
        var forms=jdbc.query("SELECT * FROM public_facilities WHERE id=?",(r,n)->{
            var f=new PublicFacilityForm();
            f.setName(r.getString("name"));f.setCity(r.getString("city"));f.setRegion(r.getString("region"));f.setTownship(r.getString("township"));
            f.setAddress(r.getString("address"));f.setPhone(r.getString("phone"));f.setLatitude(r.getBigDecimal("latitude"));f.setLongitude(r.getBigDecimal("longitude"));
            f.setVerificationMethod(r.getString("verification_method"));f.setSourceName(r.getString("source_name"));f.setSourceUrl(r.getString("source_url"));f.setVerificationNote(r.getString("verification_note"));
            f.setPartner(r.getObject("partner_hospital_id")!=null);f.setPartnerHospitalId(r.getObject("partner_hospital_id")==null?null:r.getLong("partner_hospital_id"));
            f.setPartnerConfirmationNote(r.getString("partner_confirmation_note"));f.setArchived("ARCHIVED".equals(r.getString("directory_state")));
            return f;
        },id);
        if(forms.isEmpty()) throw new IllegalArgumentException("Directory entry not found.");
        return forms.get(0);
    }
}
