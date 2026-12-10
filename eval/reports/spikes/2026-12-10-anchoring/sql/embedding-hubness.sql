WITH s AS (SELECT id, section_key, act_id, embedding, length(coalesce(text_bn,text_en)) len FROM law_section WHERE is_current AND embedding IS NOT NULL),
pairs AS (
  SELECT a.id aid, b.id bid, 1 - (a.embedding <=> b.embedding) cos,
         row_number() OVER (PARTITION BY a.id ORDER BY a.embedding <=> b.embedding) rk
  FROM s a JOIN s b ON a.id<>b.id),
knn AS (SELECT bid, count(*) FILTER (WHERE rk<=10) k_in, avg(cos) mean_cos FROM pairs GROUP BY bid),
stats AS (SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY k_in) med, percentile_cont(0.9) WITHIN GROUP (ORDER BY k_in) p90, max(k_in) mx FROM knn)
SELECT s.section_key, s.len, k.k_in, round(k.mean_cos::numeric,3) mean_cos,
       (SELECT count(*) FROM knn k2 WHERE k2.k_in > k.k_in)+1 AS rank_of_563
FROM knn k JOIN s ON s.id=k.bid
WHERE s.section_key IN ('BLA-2006:3@amend-2026','BLA-2006:148@original','BLA-2006:27@amend-2026','BLA-2006:5@original','BLA-2006:213@amend-2026','BLA-2006:100@original','BLA-2006:115@original','BLA-2006:46@amend-2026','BLA-2006:26@original','CA-1872:27@original','BLA-2006:123@amend-2013','BLA-2006:187@amend-2013','BLA-2006:149@original','BLA-2006:101@amend-2013','BLA-2006:102@original','BLA-2006:103@amend-2018','BLA-2006:108@amend-2018','BLA-2006:116@original','BLA-2006:118@amend-2026','BLA-2006:121@original','BLA-2006:126@original','BLA-2006:28@amend-2018','CA-1872:28@original')
ORDER BY k.k_in DESC;
SELECT 'stats' , med, p90, mx FROM stats;
