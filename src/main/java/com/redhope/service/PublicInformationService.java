package com.redhope.service;

import com.redhope.dto.request.PublicContentForm;
import com.redhope.entity.User;
import com.redhope.enums.*;
import com.redhope.repository.UserRepository;
import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Bilingual plain-text public information and announcements with sourced clinical guidance. */
@Service @Transactional
public class PublicInformationService {
    public record Content(long id,String slug,String type,String titleEn,String titleMy,String summaryEn,String summaryMy,
            String bodyEn,String bodyMy,String sourceName,String sourceUrl,boolean published,int displayOrder,LocalDateTime updatedAt) {
        public String path(){return "ANNOUNCEMENT".equals(type)?"/announcements/"+slug:"/health-information/"+slug;}
    }
    private final JdbcTemplate jdbc;private final UserRepository users;private final Clock clock;
    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager entityManager;
    @org.springframework.beans.factory.annotation.Autowired
    public PublicInformationService(JdbcTemplate jdbc,UserRepository users){this(jdbc,users,Clock.systemDefaultZone());}
    PublicInformationService(JdbcTemplate jdbc,UserRepository users,Clock clock){this.jdbc=jdbc;this.users=users;this.clock=clock;}
    private LocalDateTime now(){return LocalDateTime.now(clock);}
    private long editor(User actor){
        if(actor==null||actor.getId()==null)throw new AccessDeniedException("Active super admin required.");
        User current=users.findLockedById(actor.getId()).orElseThrow(()->new AccessDeniedException("Account unavailable."));
        if(entityManager!=null)entityManager.refresh(current,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        if(current.getStatus()!=UserStatus.ACTIVE||current.getRole()!=Role.ROLE_SUPER_ADMIN)throw new AccessDeniedException("Active super admin required.");return current.getId();
    }
    static String safeSource(String value){
        try{URI u=URI.create(value.trim());if(!"https".equalsIgnoreCase(u.getScheme())||u.getHost()==null||u.getUserInfo()!=null)throw new IllegalArgumentException();return u.toASCIIString();}
        catch(RuntimeException e){throw new IllegalArgumentException("Provide an official HTTPS source URL.");}
    }
    private static String req(String v,int limit,String label){if(v==null||v.isBlank()||v.trim().length()>limit)throw new IllegalArgumentException(label+" is required and must not exceed "+limit+" characters.");return v.trim();}
    private void validate(PublicContentForm f){
        if(f==null)throw new IllegalArgumentException("Bilingual content is required.");
        String slug=req(f.getSlug(),100,"Slug");if(!slug.matches("[a-z0-9]+(?:-[a-z0-9]+)*"))throw new IllegalArgumentException("Slug must use lowercase letters, numbers and single hyphens.");
        if(!Set.of("BLOOD_TYPE","PREPARATION","FAQ","GUIDE","ANNOUNCEMENT").contains(Objects.toString(f.getContentType(),"")))throw new IllegalArgumentException("Choose an allowed public content type.");
        req(f.getTitleEn(),200,"English title");req(f.getTitleMy(),200,"Burmese title");req(f.getSummaryEn(),500,"English summary");req(f.getSummaryMy(),500,"Burmese summary");req(f.getBodyEn(),12000,"English text");req(f.getBodyMy(),12000,"Burmese text");
        if(f.getDisplayOrder()==null||f.getDisplayOrder()<0||f.getDisplayOrder()>1000000)throw new IllegalArgumentException("Display order must be between 0 and 1,000,000.");
        if(!"ANNOUNCEMENT".equals(f.getContentType())){req(f.getSourceName(),200,"Official source name");safeSource(req(f.getSourceUrl(),1000,"Official source URL"));}
        else if((f.getSourceName()==null||f.getSourceName().isBlank())!=(f.getSourceUrl()==null||f.getSourceUrl().isBlank()))throw new IllegalArgumentException("Provide both an announcement source name and HTTPS URL, or leave both blank.");
        else if(f.getSourceUrl()!=null&&!f.getSourceUrl().isBlank())safeSource(f.getSourceUrl());
    }
    public long save(Long id,PublicContentForm f,User actor){
        long actorId=editor(actor);validate(f);String sourceName=empty(f.getSourceName()),sourceUrl=empty(f.getSourceUrl());
        if(id==null){jdbc.update("INSERT INTO public_content (slug,content_type,title_en,title_my,summary_en,summary_my,body_en,body_my,source_name,source_url,published,display_order,created_by,updated_by,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                f.getSlug().trim(),f.getContentType(),f.getTitleEn().trim(),f.getTitleMy().trim(),f.getSummaryEn().trim(),f.getSummaryMy().trim(),f.getBodyEn().trim(),f.getBodyMy().trim(),sourceName,sourceUrl,f.isPublished(),f.getDisplayOrder(),actorId,actorId,now(),now());
            long created = Objects.requireNonNull(jdbc.queryForObject("SELECT LAST_INSERT_ID()",Long.class));
            AdminActivity.record(jdbc,actorId,"CONTENT_CREATED",created,f.isPublished()?"Initial publication":"New draft");
            return created;}
        if(jdbc.query("SELECT id FROM public_content WHERE id=? FOR UPDATE",(rs,n)->rs.getLong(1),id).isEmpty())throw new IllegalArgumentException("Public content not found.");
        jdbc.update("UPDATE public_content SET slug=?,content_type=?,title_en=?,title_my=?,summary_en=?,summary_my=?,body_en=?,body_my=?,source_name=?,source_url=?,published=?,display_order=?,updated_by=?,updated_at=?,version=version+1 WHERE id=?",
                f.getSlug().trim(),f.getContentType(),f.getTitleEn().trim(),f.getTitleMy().trim(),f.getSummaryEn().trim(),f.getSummaryMy().trim(),f.getBodyEn().trim(),f.getBodyMy().trim(),sourceName,sourceUrl,f.isPublished(),f.getDisplayOrder(),actorId,now(),id);
        AdminActivity.record(jdbc,actorId,"CONTENT_EDITED",id,f.isPublished()?"Publication update":"Draft revision");
        return id;
    }
    private static String empty(String s){return s==null||s.isBlank()?null:s.trim();}
    private static Content map(ResultSet r,int n)throws SQLException{return new Content(r.getLong("id"),r.getString("slug"),r.getString("content_type"),r.getString("title_en"),r.getString("title_my"),r.getString("summary_en"),r.getString("summary_my"),r.getString("body_en"),r.getString("body_my"),r.getString("source_name"),r.getString("source_url"),r.getBoolean("published"),r.getInt("display_order"),r.getTimestamp("updated_at").toLocalDateTime());}
    private static final String SELECT="SELECT * FROM public_content ";
    public List<Content> published(String type,String search){
        if(type!=null&&!Set.of("BLOOD_TYPE","PREPARATION","FAQ","GUIDE","ANNOUNCEMENT").contains(type))type=null;
        if(search!=null&&search.length()>100)throw new IllegalArgumentException("Search text must be 100 characters or fewer.");
        String q=search==null||search.isBlank()?null:literalLike(search.trim());
        String sql=SELECT+"WHERE published=TRUE AND (? IS NULL OR content_type=?) AND (? IS NULL OR LOWER(CONCAT_WS(' ',title_en,title_my,summary_en,summary_my,body_en,body_my)) LIKE LOWER(?) ESCAPE '!') ORDER BY display_order,id LIMIT 200";
        return jdbc.query(sql,PublicInformationService::map,type,type,q,q);
    }
    static String literalLike(String value) { return "%"+value.replace("!","!!").replace("%","!%").replace("_","!_")+"%"; }
    public List<Content> featured(){return jdbc.query(SELECT+"WHERE published=TRUE AND content_type<>'ANNOUNCEMENT' ORDER BY display_order,id LIMIT 4",PublicInformationService::map);}
    public Content publicItem(String slug,String type){var rows=jdbc.query(SELECT+"WHERE published=TRUE AND slug=? AND content_type=?",PublicInformationService::map,slug,type);if(rows.isEmpty())throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND);return rows.get(0);}
    public Content publicHealthItem(String slug){var rows=jdbc.query(SELECT+"WHERE published=TRUE AND slug=? AND content_type<>'ANNOUNCEMENT'",PublicInformationService::map,slug);if(rows.isEmpty())throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND);return rows.get(0);}
    public List<Content> adminList(User actor){editor(actor);return jdbc.query(SELECT+"ORDER BY published DESC,content_type,display_order,id LIMIT 500",PublicInformationService::map);}
    public PublicContentForm editForm(long id,User actor){editor(actor);var rows=jdbc.query(SELECT+"WHERE id=?",PublicInformationService::map,id);if(rows.isEmpty())throw new IllegalArgumentException("Public content not found.");var c=rows.get(0);var f=new PublicContentForm();f.setSlug(c.slug());f.setContentType(c.type());f.setTitleEn(c.titleEn());f.setTitleMy(c.titleMy());f.setSummaryEn(c.summaryEn());f.setSummaryMy(c.summaryMy());f.setBodyEn(c.bodyEn());f.setBodyMy(c.bodyMy());f.setSourceName(c.sourceName());f.setSourceUrl(c.sourceUrl());f.setPublished(c.published());f.setDisplayOrder(c.displayOrder());return f;}
    public void archive(long id,User actor){long editor=editor(actor);int changed=jdbc.update("UPDATE public_content SET published=FALSE,updated_by=?,updated_at=?,version=version+1 WHERE id=?",editor,now(),id);if(changed!=1)throw new IllegalArgumentException("Public content not found.");
        AdminActivity.record(jdbc,editor,"CONTENT_ARCHIVED",id,"Withdraw from publication");
    }
}
