package com.redhope.service;

import java.time.LocalDateTime;
import java.util.List;
import com.redhope.service.PublicDirectoryService.Facility;

/** Photo fixtures for offline template tests. Application listings come from MySQL. */
public final class GovernmentFacilityCatalog {
    private GovernmentFacilityCatalog() {}
    public static final String FCDO="https://www.gov.uk/government/publications/myanmar-list-of-medical-facilitiespractitioners/list-of-medical-facilitiespractitioners-in-myanmar";
    public static List<Facility> facilities() {
        return List.of(
            facility(-1,"Yangon General Hospital","Yangon","Lanmadaw","Bogyoke Aung San Road, Lanmadaw Township, Yangon","01-256112","16.778890","96.148060"),
            facility(-2,"Mandalay General Hospital","Mandalay","Chan Aye Tharsan","30th Street, between 74th and 77th Streets, Chan Aye Tharsan Township, Mandalay","02-21041","21.977500","96.090560"),
            facility(-3,"Nay Pyi Taw General Hospital","Nay Pyi Taw","Nay Pyi Taw","1000 Bedded General Hospital, Nay Pyi Taw, Myanmar","067-420096",null,null),
            new Facility(-4,"West Yangon General Hospital","Yangon","Yangon","Kyimyindine",
                "477 Lower Kyee Myin Daing Road, corner of Thida Street, Kyimyindine Township, Yangon","01-222861",
                null,null,"OFFICIAL_SOURCE","YCDC · hospital contacts; JICA · blood-bank study (2019)",
                "https://ycdc.gov.mm/frontend_about_yangon/12",
                "Municipal contact listing; JICA 2019 study identifies the hospital's blood-bank supervisor. Historical references, not confirmation of current stock or RedHope participation. Call before visiting.",
                LocalDateTime.of(2026,12,13,0,0),"PUBLISHED",null,null,null,null),
            new Facility(-5,"Yangon Children's Hospital","Yangon","Yangon","Ahlone",
                "No. 2 Pyidaungsu Yeiktha Road, Yangon","01-222807",
                null,null,"OFFICIAL_SOURCE","FCDO · contacts (2020); JICA · blood-bank study (2019)",FCDO,
                "FCDO 2020 contact listing (Ahlone); municipal listing calls the area Dagon. JICA 2019 identifies the hospital blood-bank team. Historical references; call to confirm location and current service. No RedHope partnership or stock confirmation.",
                LocalDateTime.of(2026,12,13,0,0),"PUBLISHED",null,null,null,null)
        );
    }
    private static Facility facility(long id,String name,String region,String township,String address,String phone,String lat,String lon) {
        return new Facility(id,name,region,region,township,address,phone,
            lat==null?null:new java.math.BigDecimal(lat),lon==null?null:new java.math.BigDecimal(lon),
            "OFFICIAL_SOURCE","FCDO · facility directory (2020)",FCDO,
            "Public-source review. FCDO contacts dated 2020; call before visiting. Blood-bank references: Myanmar Red Cross / Ministry of Health. No RedHope partnership or stock confirmation.",
            LocalDateTime.of(2026,12,13,0,0),"PUBLISHED",null,null,null,null);
    }
}
