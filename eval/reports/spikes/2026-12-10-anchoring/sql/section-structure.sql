WITH s AS (SELECT * FROM law_section WHERE is_current),
terms AS (SELECT section_id, count(*) n FROM law_term WHERE kind='DEFINED_TERM' GROUP BY 1),
indeg AS (SELECT to_section_id id, kind, count(*) n FROM section_edge GROUP BY 1,2)
SELECT s.section_key, left(coalesce(s.chapter,''),28) chapter, left(coalesce(s.heading_en,''),40) heading,
 length(coalesce(s.text_bn,s.text_en)) len,
 coalesce(t.n,0) defterms,
 coalesce((SELECT n FROM indeg WHERE id=s.id AND kind='USES_DEFINITION'),0) in_usesdef,
 coalesce((SELECT n FROM indeg WHERE id=s.id AND kind='REFERS_TO'),0) in_refers,
 (SELECT count(*) FROM section_edge e WHERE e.from_section_id=s.id) outdeg
FROM s LEFT JOIN terms t ON t.section_id=s.id
WHERE s.section_key IN ('BLA-2006:3@amend-2026','BLA-2006:148@original','BLA-2006:27@amend-2026','BLA-2006:5@original','BLA-2006:213@amend-2026','BLA-2006:100@original','BLA-2006:115@original','BLA-2006:46@amend-2026','BLA-2006:26@original','CA-1872:27@original','BLA-2006:123@amend-2013','BLA-2006:187@amend-2013','BLA-2006:149@original')
ORDER BY in_usesdef DESC;
