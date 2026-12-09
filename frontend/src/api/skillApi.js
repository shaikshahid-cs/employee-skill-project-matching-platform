import axiosClient from './axiosClient';

/**
 * Skill Catalog API Service Module
 * Handles endpoints exposed by SkillController (/api/skills)
 */
export const skillApi = {
  /**
   * Endpoint #7: GET /api/skills
   * Searches/fetches skills from global catalog with optional name query parameter.
   * @param {string} [nameQuery] - Optional skill name search query
   * @returns {Promise<Array>} List<SkillResponse> { id, name }
   */
  searchSkills: (nameQuery) => {
    const query = nameQuery ? nameQuery.trim() : '';
    // /skills/search matches names and aliases; /skills ignores query parameters.
    return query
      ? axiosClient.get('/skills/search', { params: { query } })
      : axiosClient.get('/skills');
  },
};

export default skillApi;
