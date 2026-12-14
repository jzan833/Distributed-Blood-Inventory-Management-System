ALTER TABLE public_facilities
  ADD name_my VARCHAR(255),
  ADD city_my VARCHAR(100),
  ADD region_my VARCHAR(100),
  ADD township_my VARCHAR(100),
  ADD address_my VARCHAR(500);

CREATE TABLE hospital_photos (
  hospital_id BIGINT PRIMARY KEY,
  photo MEDIUMBLOB NOT NULL,
  CONSTRAINT fk_photo_hospital FOREIGN KEY (hospital_id) REFERENCES hospitals(id)
);

UPDATE public_facilities SET name_my='ရန်ကုန်ပြည်သူ့ဆေးရုံကြီး', city_my='ရန်ကုန်',
  region_my='ရန်ကုန်တိုင်းဒေသကြီး', township_my='လမ်းမတော်', address_my='ဗိုလ်ချုပ်အောင်ဆန်းလမ်း၊ လမ်းမတော်မြို့နယ်၊ ရန်ကုန်'
WHERE catalogue_id=-1;
UPDATE public_facilities SET name_my='မန္တလေးပြည်သူ့ဆေးရုံကြီး', city_my='မန္တလေး',
  region_my='မန္တလေးတိုင်းဒေသကြီး', township_my='ချမ်းအေးသာစံ', address_my='လမ်း ၃၀၊ ၇၄ လမ်းနှင့် ၇၇ လမ်းကြား၊ ချမ်းအေးသာစံမြို့နယ်၊ မန္တလေး'
WHERE catalogue_id=-2;
UPDATE public_facilities SET name_my='နေပြည်တော် ခုတင် ၁၀၀၀ ဆံ့ ပြည်သူ့ဆေးရုံကြီး', city_my='နေပြည်တော်',
  region_my='နေပြည်တော်', township_my='နေပြည်တော်', address_my='ခုတင် ၁၀၀၀ ဆံ့ ပြည်သူ့ဆေးရုံကြီး၊ နေပြည်တော်'
WHERE catalogue_id=-3;
UPDATE public_facilities SET name_my='အနောက်ပိုင်းရန်ကုန်ပြည်သူ့ဆေးရုံကြီး', city_my='ရန်ကုန်',
  region_my='ရန်ကုန်တိုင်းဒေသကြီး', township_my='ကြည့်မြင်တိုင်', address_my='အမှတ် ၄၇၇၊ အောက်ကြည့်မြင်တိုင်လမ်းနှင့် သီတာလမ်းထောင့်၊ ကြည့်မြင်တိုင်မြို့နယ်၊ ရန်ကုန်'
WHERE catalogue_id=-4;
UPDATE public_facilities SET name_my='ရန်ကုန်ကလေးဆေးရုံကြီး', city_my='ရန်ကုန်',
  region_my='ရန်ကုန်တိုင်းဒေသကြီး', township_my='အလုံ', address_my='အမှတ် ၂၊ ပြည်ထောင်စုရိပ်သာလမ်း၊ ရန်ကုန်'
WHERE catalogue_id=-5;
UPDATE public_facilities SET name_my='ပြင်ဦးလွင်ပြည်သူ့ဆေးရုံကြီး', city_my='ပြင်ဦးလွင်',
  region_my='မန္တလေးတိုင်းဒေသကြီး', township_my='ပြင်ဦးလွင်', address_my='ပြင်ဦးလွင်မြို့နယ်၊ မန္တလေးတိုင်းဒေသကြီး'
WHERE catalogue_id=-6;
UPDATE public_facilities SET name_my='စဝ်စံထွန်းဆေးရုံကြီး', city_my='တောင်ကြီး',
  region_my='ရှမ်းပြည်နယ်', township_my='တောင်ကြီး', address_my='ဗိုလ်ချုပ်အောင်ဆန်းလမ်း၊ စဝ်စံထွန်းရပ်ကွက်၊ တောင်ကြီးမြို့၊ ရှမ်းပြည်နယ်'
WHERE catalogue_id=-7;
UPDATE public_facilities SET name_my='မကွေးပြည်သူ့ဆေးရုံကြီး', city_my='မကွေး',
  region_my='မကွေးတိုင်းဒေသကြီး', township_my='မကွေး', address_my='ဆေးရုံလမ်း၊ ပြည်တော်သာ၊ ဆေးရုံရပ်ကွက်၊ မကွေးမြို့'
WHERE catalogue_id=-8;
UPDATE public_facilities SET name_my='ပဲခူးပြည်သူ့ဆေးရုံကြီး', city_my='ပဲခူး',
  region_my='ပဲခူးတိုင်းဒေသကြီး', township_my='ပဲခူး', address_my='ရုံးကြီးရပ်ကွက်၊ ပဲခူးမြို့'
WHERE catalogue_id=-9;
UPDATE public_facilities SET name_my='မြစ်ကြီးနားပြည်သူ့ဆေးရုံကြီး', city_my='မြစ်ကြီးနား',
  region_my='ကချင်ပြည်နယ်', township_my='မြစ်ကြီးနား', address_my='ဆွမ်ပရာဘွမ်လမ်းနှင့် ရုံးကြီးလမ်းဆုံ၊ ဒူကထောင်ရပ်ကွက်၊ မြစ်ကြီးနားမြို့၊ ကချင်ပြည်နယ်'
WHERE catalogue_id=-10;
UPDATE public_facilities SET name_my='ဘားအံပြည်သူ့ဆေးရုံကြီး', city_my='ဘားအံ',
  region_my='ကရင်ပြည်နယ်', township_my='ဘားအံ', address_my='ဆေးရုံလမ်း၊ အမှတ် ၁ ရပ်ကွက်၊ ဘားအံမြို့၊ ကရင်ပြည်နယ်'
WHERE catalogue_id=-11;
UPDATE public_facilities SET name_my='စစ်တွေပြည်သူ့ဆေးရုံကြီး', city_my='စစ်တွေ',
  region_my='ရခိုင်ပြည်နယ်', township_my='စစ်တွေ', address_my='လမ်းမကြီး၊ ကျေးပင်ကြီးရပ်ကွက်၊ စစ်တွေမြို့၊ ရခိုင်ပြည်နယ်'
WHERE catalogue_id=-12;
